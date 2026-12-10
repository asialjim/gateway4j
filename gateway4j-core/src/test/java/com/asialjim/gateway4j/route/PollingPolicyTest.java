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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link PollingPolicy} 的退避与抖动。
 */
class PollingPolicyTest {

    @Test
    @DisplayName("默认参数")
    void defaults() {
        PollingPolicy p = PollingPolicy.defaults();

        assertEquals(Duration.ofSeconds(60), p.interval());
        assertEquals(0.2, p.jitterRatio());
        assertEquals(Duration.ofMinutes(5), p.maxBackoff());
        assertEquals(5, p.failureAlarmAt());
    }

    @Test
    @DisplayName("成功时延迟在抖动区间内")
    void successDelayJittered() {
        PollingPolicy p = new PollingPolicy(Duration.ofSeconds(60), 0.2, Duration.ofMinutes(5), 5);

        for (int i = 0; i < 100; i++) {
            Duration d = p.nextDelay(0);
            assertTrue(d.toMillis() >= 48_000 && d.toMillis() <= 72_000,
                    "延迟应在 [48s, 72s] 内，实际 " + d);
        }
    }

    @Test
    @DisplayName("无抖动时延迟固定")
    void noJitter() {
        PollingPolicy p = new PollingPolicy(Duration.ofSeconds(60), 0, Duration.ofMinutes(5), 5);

        assertEquals(Duration.ofSeconds(60), p.nextDelay(0), "成功时就是 interval");
        assertEquals(Duration.ofMinutes(5), p.nextDelay(10), "连续失败 10 次应封顶到 maxBackoff");
    }

    @Test
    @DisplayName("失败时指数退避，封顶 maxBackoff")
    void exponentialBackoffCapped() {
        PollingPolicy p = new PollingPolicy(Duration.ofSeconds(60), 0, Duration.ofMinutes(5), 5);

        // interval × 2^(n-1)
        assertEquals(Duration.ofSeconds(60), p.nextDelay(1));
        assertEquals(Duration.ofSeconds(120), p.nextDelay(2));
        assertEquals(Duration.ofSeconds(240), p.nextDelay(3));
        // 480s 超过 300s 上限，被封顶
        assertEquals(Duration.ofMinutes(5), p.nextDelay(4));
        assertEquals(Duration.ofMinutes(5), p.nextDelay(20), "不应该溢出");
    }

    @Test
    @DisplayName("参数非法时构造失败")
    void invalidArgs() {
        assertThrows(IllegalArgumentException.class,
                () -> new PollingPolicy(Duration.ZERO, 0.2, Duration.ofMinutes(5), 5));
        assertThrows(IllegalArgumentException.class,
                () -> new PollingPolicy(Duration.ofSeconds(60), 1.5, Duration.ofMinutes(5), 5));
        assertThrows(IllegalArgumentException.class,
                () -> new PollingPolicy(Duration.ofSeconds(60), 0.2, Duration.ofSeconds(10), 5),
                "maxBackoff 不能小于 interval");
        assertThrows(IllegalArgumentException.class,
                () -> new PollingPolicy(Duration.ofSeconds(60), 0.2, Duration.ofMinutes(5), 0));
    }
}
