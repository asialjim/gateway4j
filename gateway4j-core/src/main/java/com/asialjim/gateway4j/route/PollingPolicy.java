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

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 轮询策略 —— 只对"不支持推送"的介质生效。
 *
 * <p>{@link RouteSource#subscribe} 返回 {@code true} 时不轮询；返回 {@code false} 时按这里的参数轮询。
 *
 * <h2>为什么要有抖动</h2>
 *
 * <p>10 个网关实例、间隔都是 60 秒时：
 * <pre>
 *   00:00:00  10 个实例同时查库
 *   00:01:00  10 个实例同时查库
 *   → 平均 QPS 不高，但峰值扛不住
 * </pre>
 *
 * <p>加 ±20% 抖动后，每个实例独立选 [48s, 72s]，请求自然散开。这和 {@code cache4j}
 * 给中央 TTL 加抖动是同一个道理——避免同频共振。
 *
 * <h2>为什么失败要退避</h2>
 *
 * <p>介质挂掉时不能让每个实例每秒重试、日志刷屏。期间<b>旧快照照常服务</b>——
 * 路由是变更频率极低的数据，几分钟前的快照和最新的没有实质差别。
 *
 * @param interval       轮询间隔，默认 60 秒（读缓存的介质可以配更短）
 * @param jitterRatio    抖动比例，0.2 表示实际间隔在 [0.8x, 1.2x]，默认 0.2
 * @param maxBackoff     失败退避上限，默认 5 分钟
 * @param failureAlarmAt 连续失败多少次打 WARN 告警，默认 5 次
 * @author Asial Jim
 */
public record PollingPolicy(
        Duration interval,
        double jitterRatio,
        Duration maxBackoff,
        int failureAlarmAt
) {

    public PollingPolicy {
        if (interval == null || interval.isNegative() || interval.isZero())
            throw new IllegalArgumentException("interval 必须为正");
        if (jitterRatio < 0 || jitterRatio >= 1)
            throw new IllegalArgumentException("jitterRatio 必须在 [0, 1) 内: " + jitterRatio);
        if (maxBackoff == null || maxBackoff.compareTo(interval) < 0)
            throw new IllegalArgumentException("maxBackoff 不能小于 interval");
        if (failureAlarmAt <= 0)
            throw new IllegalArgumentException("failureAlarmAt 必须为正");
    }

    /** 默认：60 秒间隔、±20% 抖动、5 分钟退避上限、连续 5 次失败告警 */
    public static PollingPolicy defaults() {
        return new PollingPolicy(Duration.ofSeconds(60), 0.2, Duration.ofMinutes(5), 5);
    }

    /** 读缓存（不查库）的介质可以用更短的间隔——成本低 */
    public static PollingPolicy cacheFriendly() {
        return new PollingPolicy(Duration.ofSeconds(30), 0.2, Duration.ofMinutes(5), 5);
    }

    /**
     * 下一次轮询的延迟（含抖动）。
     *
     * @param consecutiveFailures 连续失败次数，0 表示上次成功
     * @return 应该等多久再试
     */
    public Duration nextDelay(int consecutiveFailures) {
        if (consecutiveFailures <= 0)
            return jittered(this.interval);

        // 指数退避：interval × 2^(n-1)，封顶 maxBackoff
        long baseMillis = this.interval.toMillis();
        long backoffMillis = baseMillis << Math.min(consecutiveFailures - 1, 10);

        Duration backoff = Duration.ofMillis(Math.min(backoffMillis, this.maxBackoff.toMillis()));
        return jittered(backoff);
    }

    private Duration jittered(Duration base) {
        if (this.jitterRatio <= 0)
            return base;

        long baseMillis = base.toMillis();
        long delta = (long) (baseMillis * this.jitterRatio);
        if (delta <= 0)
            return base;

        long offset = ThreadLocalRandom.current().nextLong(-delta, delta + 1);
        return Duration.ofMillis(Math.max(1L, baseMillis + offset));
    }
}
