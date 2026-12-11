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
package com.asialjim.gateway4j.route.nacos;

import com.asialjim.gateway4j.route.RouteSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link YamlRouteParser} 解析 Nacos 配置内容。
 *
 * <p>Nacos 里的配置就是一段 YAML，结构与 {@code application.yml} 的
 * {@code gateway.routes} 完全一致——这样使用方在 YAML 和 Nacos 之间切换时，
 * 配置内容不用改。
 */
class YamlRouteParserTest {

    @Test
    @DisplayName("解析完整路由")
    void parseFullRoute() {
        String yaml = """
                gateway:
                  routes:
                    - name: user-service
                      path: /api/user/**
                      service: user-service
                      stripParts: 2
                      auth: true
                      desc: 用户中心
                """;

        List<RouteSpec> routes = YamlRouteParser.parse(yaml);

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
    @DisplayName("解析多条路由，顺序保留")
    void parseMultipleRoutes() {
        String yaml = """
                gateway:
                  routes:
                    - name: a
                      path: /a/**
                      service: svc-a
                    - name: b
                      path: /b/**
                      service: svc-b
                      auth: true
                """;

        List<RouteSpec> routes = YamlRouteParser.parse(yaml);

        assertEquals(2, routes.size());
        assertEquals("a", routes.get(0).name());
        assertEquals("b", routes.get(1).name());
        assertFalse(routes.get(0).auth());
        assertTrue(routes.get(1).auth());
    }

    @Test
    @DisplayName("缺省值：stripParts=0 / auth=false / order=0")
    void defaults() {
        String yaml = """
                gateway:
                  routes:
                    - name: a
                      path: /a/**
                      service: svc-a
                """;

        RouteSpec spec = YamlRouteParser.parse(yaml).getFirst();

        assertEquals(0, spec.stripParts());
        assertFalse(spec.auth());
        assertFalse(spec.requestDecrypt());
        assertFalse(spec.responseEncrypt());
        assertEquals(0, spec.order());
    }

    @Test
    @DisplayName("空文本返回空列表")
    void emptyYaml() {
        assertTrue(YamlRouteParser.parse(null).isEmpty());
        assertTrue(YamlRouteParser.parse("").isEmpty());
        assertTrue(YamlRouteParser.parse("   ").isEmpty());
    }

    @Test
    @DisplayName("没有 gateway.routes 节点时返回空列表")
    void noRoutesNode() {
        assertTrue(YamlRouteParser.parse("other: config").isEmpty());
    }

    @Test
    @DisplayName("根节点不是 Map 时抛异常——配置写错了")
    void invalidRoot() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> YamlRouteParser.parse("- just\n- a\n- list"));
        assertTrue(e.getMessage().contains("必须是对象"));
    }

    @Test
    @DisplayName("YAML 语法错误时抛异常并带上原因")
    void invalidSyntax() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> YamlRouteParser.parse("gateway:\n  routes:\n    - name: a\n   path: broken"));
        assertTrue(e.getMessage().contains("解析失败"));
    }

    @Test
    @DisplayName("路由配置非法（path 不以 / 开头）时抛异常")
    void invalidRouteSpec() {
        String yaml = """
                gateway:
                  routes:
                    - name: a
                      path: no-slash
                      service: svc-a
                """;

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> YamlRouteParser.parse(yaml));
        assertTrue(e.getMessage().contains("/"));
    }

    @Test
    @DisplayName("requestDecrypt / responseEncrypt 也能解析")
    void encryptFlags() {
        String yaml = """
                gateway:
                  routes:
                    - name: pay
                      path: /pay/**
                      service: pay-svc
                      requestDecrypt: true
                      responseEncrypt: true
                """;

        RouteSpec spec = YamlRouteParser.parse(yaml).getFirst();

        assertTrue(spec.requestDecrypt());
        assertTrue(spec.responseEncrypt());
    }
}
