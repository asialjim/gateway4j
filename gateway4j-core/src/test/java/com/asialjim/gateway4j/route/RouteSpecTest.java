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

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link RouteSpec} 的构造期校验。
 */
class RouteSpecTest {

    @Test
    @DisplayName("合法路由可以构造")
    void valid() {
        RouteSpec spec = new RouteSpec(
                "user-service", "/api/user/**", "user-service",
                2, true, false, false, false, 10, "用户中心");

        assertEquals("user-service", spec.name());
        assertEquals("/api/user/**", spec.path());
        assertTrue(spec.auth());
        assertEquals(10, spec.order());
    }

    @Test
    @DisplayName("service 不含协议时自动补 lb://")
    void resolvedService() {
        assertEquals("lb://user-service",
                RouteSpec.of("a", "/a", "user-service").resolvedService());

        assertEquals("http://user.internal:8080",
                RouteSpec.of("a", "/a", "http://user.internal:8080").resolvedService());
    }

    @Test
    @DisplayName("name 为空失败")
    void blankName() {
        assertThrows(NullPointerException.class,
                () -> new RouteSpec(null, "/a", "svc", 0, false, false, false, false, 0, ""));
        assertThrows(IllegalArgumentException.class,
                () -> new RouteSpec("  ", "/a", "svc", 0, false, false, false, false, 0, ""));
    }

    @Test
    @DisplayName("path 不以 / 开头失败")
    void pathMustStartWithSlash() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new RouteSpec("a", "api/user", "svc", 0, false, false, false, false, 0, ""));
        assertTrue(e.getMessage().contains("/"));
    }

    @Test
    @DisplayName("stripParts 为负失败")
    void negativeStripParts() {
        assertThrows(IllegalArgumentException.class,
                () -> new RouteSpec("a", "/a", "svc", -1, false, false, false, false, 0, ""));
    }

    @Test
    @DisplayName("desc 为 null 时归一成空串")
    void nullDescBecomesEmpty() {
        RouteSpec spec = new RouteSpec("a", "/a", "svc", 0, false, false, false, false, 0, null);
        assertEquals("", spec.desc());
    }
}
