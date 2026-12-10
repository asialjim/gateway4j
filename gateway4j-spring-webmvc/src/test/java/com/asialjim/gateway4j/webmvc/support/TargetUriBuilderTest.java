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
package com.asialjim.gateway4j.webmvc.support;

import com.asialjim.gateway4j.route.RouteSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link TargetUriBuilder} 的路径截断语义。
 */
class TargetUriBuilderTest {

    @Test
    @DisplayName("stripParts = 0 时路径原样保留")
    void noStrip() {
        assertEquals("/api/user/123", TargetUriBuilder.stripPrefix("/api/user/123", 0));
    }

    @Test
    @DisplayName("截断前 N 段")
    void strip() {
        assertEquals("/user/123", TargetUriBuilder.stripPrefix("/api/user/123", 1));
        assertEquals("/123", TargetUriBuilder.stripPrefix("/api/user/123", 2));
        assertEquals("", TargetUriBuilder.stripPrefix("/api/user/123", 3));
    }

    @Test
    @DisplayName("截断超出实际段数返回空串")
    void stripMoreThanSegments() {
        assertEquals("", TargetUriBuilder.stripPrefix("/api", 5));
        assertEquals("", TargetUriBuilder.stripPrefix("/api/user", 10));
    }

    @Test
    @DisplayName("拼接 lb:// 服务名")
    void buildWithLb() {
        // /api/user/123 截 2 段 → /123
        RouteSpec spec = new RouteSpec("u", "/api/**", "user-service", 2, false, false, false, false, 0, "");
        URI uri = TargetUriBuilder.build(spec, "/api/user/123", null);

        assertEquals("lb://user-service/123", uri.toString());
    }

    @Test
    @DisplayName("拼接 http:// 完整地址")
    void buildWithHttp() {
        RouteSpec spec = new RouteSpec("u", "/api/**", "http://user.internal:8080", 1, false, false, false, false, 0, "");
        URI uri = TargetUriBuilder.build(spec, "/api/user", null);

        assertEquals("http://user.internal:8080/user", uri.toString());
    }

    @Test
    @DisplayName("query string 保留")
    void keepQuery() {
        RouteSpec spec = new RouteSpec("u", "/api/**", "svc", 1, false, false, false, false, 0, "");
        URI uri = TargetUriBuilder.build(spec, "/api/user", "a=1&b=2");

        assertEquals("lb://svc/user?a=1&b=2", uri.toString());
    }

    @Test
    @DisplayName("截断后路径为空时不加多余的 /")
    void emptyRemaining() {
        RouteSpec spec = new RouteSpec("u", "/api", "svc", 1, false, false, false, false, 0, "");
        URI uri = TargetUriBuilder.build(spec, "/api", null);

        assertEquals("lb://svc", uri.toString());
    }
}
