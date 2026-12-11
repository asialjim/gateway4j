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
package com.asialjim.gateway4j.route.jdbc;

import com.asialjim.gateway4j.error.RouteLoadException;
import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 从数据库读路由，用 cache4j 两层缓存挡住压力。
 *
 * <h2>问题的量化</h2>
 *
 * <p>N 个网关实例，路由存在数据库：
 * <pre>
 *   朴素做法：每个实例每 60 秒 SELECT 全表
 *     10 实例 × 每分钟 500 行 = 每分钟 5000 行传输
 *     其中 99.9% 的轮询结果是"没变"
 * </pre>
 *
 * <p>用 cache4j：
 * <pre>
 *   每个实例每 30 秒读一次「版本号」
 *     ├─ 命中本地缓存   → 零网络开销
 *     ├─ 版本没变       → 什么都不做
 *     └─ 版本变了       → 取缓存里的整份路由（中央缓存有，不查库）
 * </pre>
 *
 * <h2>写入侧怎么做</h2>
 *
 * <p>管理后台改路由时：
 * <pre>{@code
 * @Transactional
 * public void upsert(RouteSpec spec) {
 *     repository.save(spec);
 *     cacheManager.getCache(NS_VERSION).evict(VERSION_KEY);
 *     cacheManager.getCache(NS_TABLE).evict(TABLE_KEY);
 * }
 * }</pre>
 *
 * <p><b>两处 evict 都要做</b>：版本号失效让所有节点下次轮询发现变化；
 * 路由表失效让持有旧表的节点重新查库。只 evict 版本号不够——节点可能读到新版本号
 * 但拿到旧表（本地副本还没对账）。
 *
 * <h2>为什么用 cache4j 而不是直接 RedisTemplate</h2>
 *
 * <p>要自己实现的东西：key 编码、本地缓存、本地副本失效策略、跨节点一致性、TTL 抖动。
 * 那就是 cache4j 的全部内容。
 *
 * @author Asial Jim
 */
@Slf4j
public class JdbcCache4jRouteSource implements RouteSource {

    /** cache4j 的 namespace —— 与 cache4j 的 CacheBlock 声明保持一致的字符串 */
    public static final String NS_VERSION = "gw:route:version";
    public static final String NS_TABLE = "gw:route:table";

    /** 这两个 namespace 里的唯一 key */
    public static final String VERSION_KEY = "v";
    public static final String TABLE_KEY = "t";

    private final GatewayRouteRepository repository;
    private final CacheManager cacheManager;

    /** 本实例上次读到的版本号。volatile：`load()` 可能在 push 线程和轮询线程上跑 */
    private volatile long localVersion = -1L;

    public JdbcCache4jRouteSource(GatewayRouteRepository repository, CacheManager cacheManager) {
        this.repository = repository;
        this.cacheManager = cacheManager;
    }

    @Override
    public List<RouteSpec> load() {
        Long remoteVersion = readVersion();

        // 版本没变：直接用缓存里的路由表，不查库
        if (remoteVersion != null && remoteVersion == this.localVersion) {
            RouteTable cached = readTable();
            if (cached != null) {
                if (log.isDebugEnabled())
                    log.debug("[gateway]-jdbc-版本未变，命中缓存 version={} count={}",
                            remoteVersion, cached.routes().size());
                return cached.routes();
            }
        }

        // 版本变了或缓存空了：查库，回填
        List<RouteSpec> routes = this.repository.findAllEnabled();

        long version = remoteVersion == null ? 0L : remoteVersion;
        writeVersion(version);
        writeTable(routes);
        this.localVersion = version;

        if (log.isDebugEnabled())
            log.debug("[gateway]-jdbc-查库并回填 version={} count={}", version, routes.size());

        return routes;
    }

    @Override
    public boolean subscribe(RouteChangeCallback callback) {
        // 没有推送通道，让 RouteLoader 轮询
        return false;
    }

    @Override
    public String sourceId() {
        return "db:gateway_route";
    }

    // ------------------------------------------------------------------ cache4j 读写

    private Long readVersion() {
        Cache cache = cacheManager.getCache(NS_VERSION);
        if (cache == null)
            return null;

        Cache.ValueWrapper wrapper = cache.get(VERSION_KEY);
        if (wrapper == null)
            return null;

        Object value = wrapper.get();
        return value instanceof Number n ? n.longValue() : null;
    }

    private void writeVersion(long version) {
        Cache cache = cacheManager.getCache(NS_VERSION);
        if (cache != null)
            cache.put(VERSION_KEY, version);
    }

    private RouteTable readTable() {
        Cache cache = cacheManager.getCache(NS_TABLE);
        if (cache == null)
            return null;

        Cache.ValueWrapper wrapper = cache.get(TABLE_KEY);
        return wrapper == null ? null : (RouteTable) wrapper.get();
    }

    private void writeTable(List<RouteSpec> routes) {
        Cache cache = cacheManager.getCache(NS_TABLE);
        if (cache != null)
            cache.put(TABLE_KEY, new RouteTable(routes));
    }

    /**
     * 路由表的包装。
     *
     * <p>不直接缓存 {@code List<RouteSpec>}：泛型擦除后 Redis 反序列化拿不到元素类型，
     * 会得到 {@code List<LinkedHashMap>}。用一个具名类型，Jackson 能带上类型信息。
     */
    public record RouteTable(List<RouteSpec> routes) implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        public RouteTable {
            routes = List.copyOf(routes);
        }
    }

    /** 读取失败时抛这个（介质层的包装） */
    static RouteLoadException readFailed(Throwable cause) {
        return new RouteLoadException("从数据库读取路由失败", cause);
    }
}
