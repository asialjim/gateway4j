/*
 * Copyright 2014-2026 <a href="mailto:asialjim@hotmail.com">Asial Jim</a>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.asialjim.gateway4j.route;

import com.asialjim.gateway4j.error.RouteLoadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 路由编排核心 —— 加载、校验、原子替换、通知。
 *
 * <h2>全有或全无</h2>
 *
 * <p>{@link #reload()} 先构建完整的新快照，全部校验通过才替换：
 *
 * <pre>
 *   ① source.load()            失败 → 抛异常，旧快照保留
 *   ② validator.validate()     失败 → 抛异常，旧快照保留
 *   ③ 编译 RoutePattern        失败 → 抛异常，旧快照保留
 *   ④ new RouteSnapshot(...)   构建成功
 *   ⑤ current.set(next)        原子替换 —— 这里是唯一的写点
 *   ⑥ 通知监听者
 * </pre>
 *
 * <p>任何一步失败，{@code current} 保持不变。<b>没有"部分更新"这个中间状态。</b>
 *
 * <p>这一点与常见实现不同：先清空再逐条加，中途某条失败就跳过——结果旧路由没了、
 * 新路由不完整，对应的服务全部 404，而配置文件看起来是正确的。那种故障现象和原因
 * 之间没有任何关联，要排查几小时。
 *
 * <h2>并发</h2>
 *
 * <ul>
 *   <li><b>读无锁</b>：{@link #current()} 就是 {@code AtomicReference.get()}</li>
 *   <li><b>写串行</b>：{@link #reload()} 持 {@link ReentrantLock}，且跑在单线程 executor 上</li>
 *   <li><b>不阻塞读</b>：reload 期间读线程照常服务旧快照</li>
 * </ul>
 *
 * <h2>线程模型</h2>
 *
 * <p>{@link RouteSource#load()} 可能很慢（查库、读配置中心），所以永远不跑在请求线程上：
 * <ul>
 *   <li>启动时：{@link #start()} 同步加载一次（快速失败，路由错了就别启动）</li>
 *   <li>推送：{@link RouteSource#subscribe} 的回调调 {@link #reloadAsync()}，切到 reload 线程</li>
 *   <li>轮询：{@link ScheduledExecutorService} 按 {@link PollingPolicy} 触发</li>
 * </ul>
 *
 * @author Asial Jim
 */
public final class RouteLoader implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RouteLoader.class);

    private final RouteSource source;
    private final RouteValidator validator;
    private final PollingPolicy pollingPolicy;

    /** 当前快照 —— 读线程唯一的入口，无锁 */
    private final AtomicReference<RouteSnapshot> current;

    /** 单调递增的版本号，跨 reload 不重置 */
    private final AtomicLong versionSeq = new AtomicLong(0);

    /** 监听器。用 CopyOnWriteArrayList：注册在启动期，通知在高频路径上 */
    private final List<RouteChangeListener> listeners = new CopyOnWriteArrayList<>();

    /** reload 串行锁 */
    private final ReentrantLock reloadLock = new ReentrantLock();

    /** reload 专用线程 —— 单线程，天然保证串行，且不占请求线程 */
    private final ExecutorService reloadExecutor;

    /** 轮询定时器。只有在 subscribe() 返回 false 时才启动 */
    private ScheduledExecutorService pollScheduler;

    /** 连续失败次数，用于指数退避 */
    private final AtomicLong consecutiveFailures = new AtomicLong(0);

    private volatile boolean started = false;

    public RouteLoader(RouteSource source) {
        this(source, RouteValidator.standard(), PollingPolicy.defaults());
    }

    public RouteLoader(RouteSource source, RouteValidator validator, PollingPolicy pollingPolicy) {
        this.source = Objects.requireNonNull(source, "source 不能为空");
        this.validator = Objects.requireNonNull(validator, "validator 不能为空");
        this.pollingPolicy = Objects.requireNonNull(pollingPolicy, "pollingPolicy 不能为空");

        this.current = new AtomicReference<>(RouteSnapshot.empty(source.sourceId()));
        this.reloadExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "gateway4j-route-reload");
            t.setDaemon(true);
            return t;
        });
    }

    // ------------------------------------------------------------------ 读

    /**
     * 当前快照 —— 请求路径上唯一的调用点。
     *
     * <p>无锁、无分配，纳秒级。
     *
     * @return 当前快照，永不为 {@code null}
     */
    public RouteSnapshot current() {
        return this.current.get();
    }

    public RouteSource source() {
        return this.source;
    }

    // ------------------------------------------------------------------ 生命周期

    /**
     * 启动：同步加载一次，然后订阅或轮询。
     *
     * <p><b>首次加载是同步的</b>——路由错了就别启动，别等服务跑起来才发现所有请求 404。
     *
     * @throws RouteLoadException 首次加载失败
     */
    public void start() {
        if (this.started)
            throw new IllegalStateException("RouteLoader 已经启动过");
        this.started = true;

        log.debug("[gateway]-路由-开始首次加载 source={}", this.source.sourceId());
        reload();

        boolean pushed = this.source.subscribe(this::reloadAsync);

        if (pushed) {
            log.debug("[gateway]-路由-介质支持推送，不轮询 source={}", this.source.sourceId());
        } else {
            log.debug("[gateway]-路由-介质不支持推送，按 {} 轮询 source={}",
                    this.pollingPolicy.interval(), this.source.sourceId());
            startPolling();
        }
    }

    private void startPolling() {
        this.pollScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "gateway4j-route-poll");
            t.setDaemon(true);
            return t;
        });
        scheduleNextPoll();
    }

    private void scheduleNextPoll() {
        ScheduledExecutorService scheduler = this.pollScheduler;
        if (scheduler == null || scheduler.isShutdown())
            return;

        long delayMillis = this.pollingPolicy.nextDelay((int) this.consecutiveFailures.get()).toMillis();

        try {
            scheduler.schedule(() -> {
                try {
                    reload();
                    long previous = this.consecutiveFailures.getAndSet(0);
                    if (previous > 0)
                        log.debug("[gateway]-路由-轮询恢复 连续失败次数={}", previous);
                } catch (Throwable e) {
                    long failures = this.consecutiveFailures.incrementAndGet();
                    if (failures == this.pollingPolicy.failureAlarmAt())
                        log.warn("[gateway]-路由-轮询连续失败 {} 次，继续退避重试 source={}",
                                failures, this.source.sourceId(), e);
                    else
                        log.debug("[gateway]-路由-轮询失败 次数={} source={}",
                                failures, this.source.sourceId(), e);
                } finally {
                    scheduleNextPoll();
                }
            }, delayMillis, TimeUnit.MILLISECONDS);
        } catch (Throwable e) {
            // scheduler 已关闭（close() 期间），正常退出
            log.debug("[gateway]-路由-轮询调度终止 source={}", this.source.sourceId());
        }
    }

    @Override
    public void close() {
        ScheduledExecutorService scheduler = this.pollScheduler;
        if (scheduler != null)
            scheduler.shutdownNow();
        this.reloadExecutor.shutdownNow();
        log.debug("[gateway]-路由-已关闭 source={}", this.source.sourceId());
    }

    // ------------------------------------------------------------------ 加载

    /**
     * 同步重新加载。
     *
     * <p>失败时旧快照保持不变，异常向上抛。
     *
     * @return 新快照
     * @throws RouteLoadException 加载或校验失败
     */
    public RouteSnapshot reload() {
        this.reloadLock.lock();
        try {
            List<RouteSpec> loaded = this.source.load();
            if (loaded == null)
                throw RouteLoadException.invalid("load() 返回 null，应该是列表");

            List<RouteSpec> valid = this.validator.validate(loaded);

            // 编译 RoutePattern —— 失败就整体失败，不留半份
            List<CompiledRoute> compiled = new ArrayList<>(valid.size());
            for (RouteSpec spec : valid)
                compiled.add(CompiledRoute.of(spec));

            RouteSnapshot previous = this.current.get();
            RouteSnapshot next = new RouteSnapshot(
                    this.versionSeq.incrementAndGet(),
                    Instant.now(),
                    List.copyOf(valid),
                    List.copyOf(compiled),
                    this.source.sourceId());

            this.current.set(next);

            log.debug("[gateway]-路由-已加载 version={} count={} source={} 上一版={}",
                    next.version(), next.size(), next.sourceId(), previous.version());

            notifyListeners(next, previous);
            return next;

        } finally {
            this.reloadLock.unlock();
        }
    }

    /**
     * 异步重新加载 —— 推送回调、轮询定时器都用它。
     *
     * <p>切到 reload 单线程 executor，不阻塞调用方。失败只记日志，不抛出。
     */
    public void reloadAsync() {
        try {
            this.reloadExecutor.submit(() -> {
                try {
                    reload();
                } catch (Throwable e) {
                    log.warn("[gateway]-路由-异步重载失败，保持旧快照 source={}",
                            this.source.sourceId(), e);
                }
            });
        } catch (Throwable e) {
            // executor 已关闭
            log.debug("[gateway]-路由-异步重载已终止 source={}", this.source.sourceId());
        }
    }

    private void notifyListeners(RouteSnapshot next, RouteSnapshot previous) {
        // 内容完全一致就不通知，避免无谓的重建（推送介质可能重复推同样的内容）
        if (sameContent(previous, next)) {
            log.debug("[gateway]-路由-内容未变，跳过通知 version={}", next.version());
            return;
        }

        for (RouteChangeListener listener : this.listeners) {
            try {
                listener.onRouteChanged(next);
            } catch (Throwable e) {
                // 一个监听器失败不影响其它
                log.warn("[gateway]-路由-监听器失败 type={}",
                        listener.getClass().getSimpleName(), e);
            }
        }
    }

    /** 判断两份快照的内容是否等价（忽略 version / loadedAt） */
    private static boolean sameContent(RouteSnapshot a, RouteSnapshot b) {
        if (a == null || b == null)
            return false;
        // 空快照 → 首个非空快照，必须通知
        if (a.isEmpty() != b.isEmpty())
            return false;
        if (a.isEmpty())
            return true;
        return a.routes().equals(b.routes());
    }

    // ------------------------------------------------------------------ 监听器

    public void addListener(RouteChangeListener listener) {
        Objects.requireNonNull(listener, "listener 不能为空");
        this.listeners.add(listener);
    }

    public void removeListener(RouteChangeListener listener) {
        this.listeners.remove(listener);
    }
}
