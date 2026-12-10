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
package com.asialjim.gateway4j.route.yaml;

import com.asialjim.gateway4j.route.RouteSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link YamlRouteSource} 从 {@code Environment} 读路由。
 */
class YamlRouteSourceTest {

    @Test
    @DisplayName("从 Environment 读出完整路由")
    void loadFromEnvironment() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.routes[0].name", "user-service")
                .withProperty("gateway.routes[0].path", "/api/user/**")
                .withProperty("gateway.routes[0].service", "user-service")
                .withProperty("gateway.routes[0].stripParts", "2")
                .withProperty("gateway.routes[0].auth", "true")
                .withProperty("gateway.routes[0].desc", "用户中心");

        YamlRouteSource source = new YamlRouteSource(env);
        List<RouteSpec> routes = source.load();

        assertEquals(1, routes.size());
        RouteSpec spec = routes.getFirst();
        assertEquals("user-service", spec.name());
        assertEquals("/api/user/**", spec.path());
        assertEquals("user-service", spec.service());
        assertEquals(2, spec.stripParts());
        assertTrue(spec.auth());
        assertEquals("用户中心", spec.desc());
    }

    @Test
    @DisplayName("未配置路由时返回空列表")
    void emptyWhenNotConfigured() {
        YamlRouteSource source = new YamlRouteSource(new MockEnvironment());
        assertTrue(source.load().isEmpty());
    }

    @Test
    @DisplayName("缺省值：stripParts=0 / auth=false / order=0")
    void defaults() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.routes[0].name", "a")
                .withProperty("gateway.routes[0].path", "/a/**")
                .withProperty("gateway.routes[0].service", "svc-a");

        RouteSpec spec = new YamlRouteSource(env).load().getFirst();

        assertEquals(0, spec.stripParts());
        assertFalse(spec.auth());
        assertFalse(spec.requestDecrypt());
        assertEquals(0, spec.order());
        assertEquals("", spec.desc());
    }

    @Test
    @DisplayName("非法配置在 load 时抛出——不留到运行期")
    void invalidConfigFailsAtLoad() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.routes[0].name", "a")
                .withProperty("gateway.routes[0].path", "no-slash")     // ← 非法
                .withProperty("gateway.routes[0].service", "svc-a");

        YamlRouteSource source = new YamlRouteSource(env);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, source::load);
        assertTrue(e.getMessage().contains("/"));
    }

    @Test
    @DisplayName("subscribe 返回 true —— 用 Spring 事件驱动，不轮询")
    void subscribeReturnsTrue() {
        YamlRouteSource source = new YamlRouteSource(new MockEnvironment());
        assertTrue(source.subscribe(() -> { }));
    }

    @Test
    @DisplayName("sourceId 标识来源")
    void sourceId() {
        assertEquals("yaml:application.yaml",
                new YamlRouteSource(new MockEnvironment()).sourceId());
    }

    @Test
    @DisplayName("EnvironmentChangeEvent 触发回调")
    void environmentChangeTriggersCallback() {
        YamlRouteSource source = new YamlRouteSource(new MockEnvironment());

        java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
        source.subscribe(count::incrementAndGet);

        source.onApplicationEvent(new org.springframework.cloud.context.environment.EnvironmentChangeEvent(java.util.Set.of("gateway.routes")));

        assertEquals(1, count.get());
    }

    @Test
    @DisplayName("未订阅时收到事件不炸")
    void eventBeforeSubscribeIsSafe() {
        YamlRouteSource source = new YamlRouteSource(new MockEnvironment());
        assertDoesNotThrow(() -> source.onApplicationEvent(
                new org.springframework.cloud.context.environment.EnvironmentChangeEvent(java.util.Set.of("x"))));
    }
}
