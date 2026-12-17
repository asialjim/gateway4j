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

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code order} 的匹配优先级。
 *
 * <p>这是两套栈一致性的关键：WebFlux 把 order 交给 SCC 排序，WebMVC 靠
 * {@link RouteSnapshot} 构造时排序。如果后者不做，同一份配置在两套栈上
 * 会匹配到不同路由——用户从 WebMVC 切到 WebFlux 就会遇到"路由变了"。
 *
 * @author Asial Jim
 */
class RouteOrderTest {

    private static RouteSpec spec(String name, String path, int order) {
        return new RouteSpec(name, path, "http://svc", 0, false, false, false, order, null);
    }

    private static RouteSnapshot snapshot(RouteSpec... specs) {
        List<RouteSpec> routes = List.of(specs);
        List<CompiledRoute> compiled = routes.stream()
                .map(s -> new CompiledRoute(s, RoutePattern.compile(s.path())))
                .toList();
        return new RouteSnapshot(1, Instant.now(), routes, compiled, "test");
    }

    @Test
    @DisplayName("order 小的先匹配 —— 即使它在配置里写在后面")
    void smallerOrderWins() {
        // 兜底路由写在前面、业务路由写在后面，但 order 是反的
        RouteSnapshot s = snapshot(
                spec("catch-all", "/**", 9999),
                spec("user", "/api/user/**", 10));

        assertEquals("user", s.match("/api/user/123").orElseThrow().spec().name());
    }

    @Test
    @DisplayName("没有 order 时保持声明顺序（排序是稳定的）")
    void stableWhenOrderEqual() {
        RouteSnapshot s = snapshot(
                spec("first", "/api/**", 0),
                spec("second", "/**", 0));

        assertEquals("first", s.match("/api/x").orElseThrow().spec().name());
    }

    @Test
    @DisplayName("routes() 与 compiled() 排序后仍然配对")
    void routesAndCompiledStayPaired() {
        RouteSnapshot s = snapshot(
                spec("late", "/late/**", 100),
                spec("early", "/early/**", 1),
                spec("mid", "/mid/**", 50));

        // 两边顺序都该是 early → mid → late
        assertEquals(List.of("early", "mid", "late"),
                s.routes().stream().map(RouteSpec::name).toList());
        assertEquals(List.of("early", "mid", "late"),
                s.compiled().stream().map(c -> c.spec().name()).toList());

        // 配对没坏：按名字能找到正确的 pattern
        assertEquals("/early/**", s.compiled().get(0).spec().path());
        assertEquals("/late/**", s.compiled().get(2).spec().path());
    }

    @Test
    @DisplayName("排序后匹配行为正确 —— early 抢在 late 之前")
    void matchRespectsSortedOrder() {
        RouteSnapshot s = snapshot(
                spec("late", "/**", 100),
                spec("early", "/**", 1));

        // 两条都能匹配，order 小的赢
        assertEquals("early", s.match("/anything").orElseThrow().spec().name());
    }

    @Test
    @DisplayName("单条路由不触发排序逻辑")
    void singleRouteNoSort() {
        RouteSnapshot s = snapshot(spec("only", "/a/**", 0));

        assertEquals(1, s.routes().size());
        assertEquals("only", s.match("/a/x").orElseThrow().spec().name());
    }
}
