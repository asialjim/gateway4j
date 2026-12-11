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
package com.asialjim.gateway4j.webflux.handler;

import com.asialjim.gateway4j.route.CompiledRoute;
import com.asialjim.gateway4j.route.RoutePattern;
import com.asialjim.gateway4j.route.RouteSnapshot;
import com.asialjim.gateway4j.route.RouteSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.route.RouteDefinition;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link RouteDefinitionConverter} 的转换测试。
 *
 * <p>过滤器的<b>顺序</b>是这里最要紧的断言——顺序错了，认证就会跑在解密之后，
 * 未认证的请求也能消耗解密算力。
 *
 * @author Asial Jim
 */
class RouteDefinitionConverterTest {

    private final RouteDefinitionConverter converter = new RouteDefinitionConverter();

    private static RouteSpec spec(String name, String path, String service) {
        return new RouteSpec(name, path, service, 0, true, false, false, false, 0, null);
    }

    private static List<String> filterNames(RouteDefinition def) {
        return def.getFilters().stream().map(FilterDefinition::getName).toList();
    }

    @Test
    @DisplayName("基本字段映射：name → id，service → uri，path → Path 断言")
    void mapsBasicFields() {
        RouteDefinition def = converter.convert(
                        snapshot(spec("user", "/user/**", "http://user-svc")))
                .getFirst();

        assertEquals("user", def.getId());
        assertEquals("http://user-svc", def.getUri().toString());
        assertEquals(1, def.getPredicates().size());
        assertEquals("Path", def.getPredicates().getFirst().getName());
        assertEquals("/user/**", def.getPredicates().getFirst().getArgs().get("pattern"));
    }

    @Test
    @DisplayName("auth=true 用 Gateway4jAuth，false 用 Gateway4jAnno")
    void picksAuthFilter() {
        assertEquals("Gateway4jAuth", filterNames(converter.convert(
                snapshot(spec("a", "/a/**", "http://s"))).getFirst()).getFirst());
    }

    @Test
    @DisplayName("auth=false 时用匿名过滤器，不是不带过滤器")
    void anonymousUsesAnnoFilter() {
        RouteSpec anon = new RouteSpec("a", "/a/**", "http://s",
                0, false, false, false, false, 0, null);

        /*
         * "不需要认证就什么都不做"是错的：客户端传来的身份头必须抹掉，
         * 否则下游读 x-user-id 时会被伪造。所以匿名路由也要有过滤器。
         */
        assertEquals("Gateway4jAnno", filterNames(converter.convert(snapshot(anon)).getFirst()).getFirst());
    }

    @Test
    @DisplayName("全开时过滤器顺序：auth → decrypt → strip → encrypt")
    void filterOrderIsFixed() {
        RouteSpec full = new RouteSpec("a", "/a/**", "http://s",
                2, true, true, true, false, 0, null);

        List<String> names = filterNames(converter.convert(snapshot(full)).getFirst());

        assertEquals(List.of(
                "Gateway4jAuth",
                "Gateway4jDecrypt",
                "StripPrefix",
                "Gateway4jEncrypt"
        ), names);
    }

    @Test
    @DisplayName("认证永远排在解密之前 —— 未认证请求不该消耗解密算力")
    void authBeforeDecrypt() {
        RouteSpec withDecrypt = new RouteSpec("a", "/a/**", "http://s",
                0, true, true, false, false, 0, null);

        List<String> names = filterNames(converter.convert(snapshot(withDecrypt)).getFirst());

        assertTrue(names.indexOf("Gateway4jAuth") < names.indexOf("Gateway4jDecrypt"),
                "认证必须在解密之前：" + names);
    }

    @Test
    @DisplayName("stripParts=0 时不加 StripPrefix")
    void skipsStripWhenZero() {
        assertFalse(filterNames(converter.convert(
                snapshot(spec("a", "/a/**", "http://s"))).getFirst()).contains("StripPrefix"));
    }

    @Test
    @DisplayName("StripPrefix 的参数是 stripParts 的字符串形式")
    void stripPrefixCarriesParts() {
        RouteSpec withStrip = new RouteSpec("a", "/a/**", "http://s",
                3, true, false, false, false, 0, null);

        FilterDefinition strip = converter.convert(snapshot(withStrip)).getFirst()
                .getFilters().stream()
                .filter(f -> "StripPrefix".equals(f.getName()))
                .findFirst().orElseThrow();

        assertEquals("3", strip.getArgs().get("parts"));
    }

    @Test
    @DisplayName("不开加解密时只有 auth/anno 一个过滤器")
    void minimalFilters() {
        assertEquals(1, converter.convert(snapshot(spec("a", "/a/**", "http://s")))
                .getFirst().getFilters().size());
    }

    @Test
    @DisplayName("多条路由保持快照里的顺序")
    void preservesRouteOrder() {
        List<RouteDefinition> defs = converter.convert(snapshot(
                spec("first", "/1/**", "http://a"),
                spec("second", "/2/**", "http://b"),
                spec("third", "/3/**", "http://c")));

        assertEquals(List.of("first", "second", "third"),
                defs.stream().map(RouteDefinition::getId).toList());
    }

    @Test
    @DisplayName("order 字段透传")
    void passesOrder() {
        RouteSpec ordered = new RouteSpec("a", "/a/**", "http://s",
                0, true, false, false, false, 42, null);

        assertEquals(42, converter.convert(snapshot(ordered)).getFirst().getOrder());
    }

    /** 构造快照 —— compiled 必须与 routes 等长，用真实的 RoutePattern 编译 */
    private static RouteSnapshot snapshot(RouteSpec... specs) {
        List<RouteSpec> routes = List.of(specs);
        List<CompiledRoute> compiled = routes.stream()
                .map(s -> new CompiledRoute(s, RoutePattern.compile(s.path())))
                .toList();
        return new RouteSnapshot(1, Instant.now(), routes, compiled, "test");
    }
}
