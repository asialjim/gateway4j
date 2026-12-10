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

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link RoutePattern} 的匹配语义。
 */
class RoutePatternTest {

    @Test
    @DisplayName("精确匹配")
    void exact() {
        RoutePattern p = RoutePattern.compile("/api/user");

        assertTrue(p.matches("/api/user"));
        assertFalse(p.matches("/api/user/123"));
        assertFalse(p.matches("/api/userx"));
        assertFalse(p.matches("/api"));
    }

    @Test
    @DisplayName("单段通配 * 不跨 /")
    void singleWildcard() {
        RoutePattern p = RoutePattern.compile("/api/*/detail");

        assertTrue(p.matches("/api/user/detail"));
        assertTrue(p.matches("/api/1/detail"));
        assertFalse(p.matches("/api/user/x/detail"), "* 不该跨段");
        assertFalse(p.matches("/api//detail"), "* 至少要一个字符");
    }

    @Test
    @DisplayName("多段通配 ** 匹配剩余全部（含零段）")
    void multiWildcard() {
        RoutePattern p = RoutePattern.compile("/api/**");

        assertTrue(p.matches("/api"));
        assertTrue(p.matches("/api/"));
        assertTrue(p.matches("/api/user"));
        assertTrue(p.matches("/api/user/123/detail"));
        assertFalse(p.matches("/other/api"));
    }

    @Test
    @DisplayName("路径变量 {var} 匹配一段")
    void pathVariable() {
        RoutePattern p = RoutePattern.compile("/api/user/{id}");

        assertTrue(p.matches("/api/user/123"));
        assertTrue(p.matches("/api/user/abc"));
        assertFalse(p.matches("/api/user/123/detail"));
        assertFalse(p.matches("/api/user/"), "变量至少要一个字符");

        assertEquals(List.of("id"), p.variables());
    }

    @Test
    @DisplayName("正则元字符被转义，不当成正则用")
    void regexMetacharEscaped() {
        RoutePattern p = RoutePattern.compile("/api/a.b");

        assertTrue(p.matches("/api/a.b"));
        assertFalse(p.matches("/api/axb"), ". 应该按字面匹配，不是任意字符");
    }

    @Test
    @DisplayName("根路径")
    void root() {
        RoutePattern p = RoutePattern.compile("/");

        assertTrue(p.matches("/"));
        assertFalse(p.matches("/api"));
    }

    @Test
    @DisplayName("path 不以 / 开头时编译失败")
    void invalidPath() {
        assertThrows(IllegalArgumentException.class, () -> RoutePattern.compile("api/user"));
        assertThrows(IllegalArgumentException.class, () -> RoutePattern.compile(null));
    }
}
