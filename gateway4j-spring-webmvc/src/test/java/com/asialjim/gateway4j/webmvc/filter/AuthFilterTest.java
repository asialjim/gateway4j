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
package com.asialjim.gateway4j.webmvc.filter;

import com.asialjim.gateway4j.route.CredentialSource;
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.Credential;
import com.asialjim.gateway4j.security.IdentityInjector;
import com.asialjim.gateway4j.security.Principal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link AuthFilter} 的认证与身份注入行为。
 */
class AuthFilterTest {

    private static ServerRequest request(String path, Map<String, String> headers) {
        MockHttpServletRequest servlet = new MockHttpServletRequest("GET", path);
        headers.forEach(servlet::addHeader);
        return ServerRequest.create(servlet, List.of());
    }

    /**
     * 带 Cookie 的请求 —— 验证 COOKIE 来源。
     *
     * <p>必须用 {@code setCookies}，不能靠 {@code addHeader("Cookie", ...)}：
     * 后者不会被 {@code ServerRequest.cookies()} 解析出来（实测读到空）。
     */
    private static ServerRequest cookieRequest(String path, Map<String, String> cookies) {
        MockHttpServletRequest servlet = new MockHttpServletRequest("GET", path);
        servlet.setCookies(cookies.entrySet().stream()
                .map(e -> new jakarta.servlet.http.Cookie(e.getKey(), e.getValue()))
                .toArray(jakarta.servlet.http.Cookie[]::new));
        return ServerRequest.create(servlet, List.of());
    }

    @Test
    @DisplayName("没带凭证时返回 401")
    void noCredential() throws Exception {
        AuthFilter filter = new AuthFilter(
                c -> Optional.empty(),
                (p, c) -> Map.of(), CredentialSource.defaults());

        ServerResponse response = filter.filter(
                request("/api/user", Map.of()),
                r -> ServerResponse.ok().build());

        assertEquals(401, response.statusCode().value());
    }

    @Test
    @DisplayName("认证失败返回 401")
    void authFailed() throws Exception {
        AuthFilter filter = new AuthFilter(
                c -> Optional.empty(),
                (p, c) -> Map.of(), CredentialSource.defaults());

        ServerResponse response = filter.filter(
                request("/api/user", Map.of("x-web4j-token", "bad-token")),
                r -> ServerResponse.ok().build());

        assertEquals(401, response.statusCode().value());
    }

    @Test
    @DisplayName("认证通过时把注入头应用到转发请求")
    void injectsHeaders() throws Exception {
        Authenticator authenticator = c -> Optional.of(Principal.of("10086", "sess-1"));
        IdentityInjector injector = (p, c) -> {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("x-user-id", null);          // 先删
            h.put("x-user-id", p.userid());    // 再写
            return h;
        };

        AtomicReference<ServerRequest> seen = new AtomicReference<>();
        AuthFilter filter = new AuthFilter(authenticator, injector, CredentialSource.defaults());

        filter.filter(
                request("/api/user", Map.of("x-web4j-token", "good-token", "x-user-id", "999")),
                r -> {
                    seen.set(r);
                    return ServerResponse.ok().build();
                });

        assertEquals("10086", seen.get().headers().firstHeader("x-user-id"),
                "应该用网关认证的身份覆盖客户端伪造的值");
    }

    @Test
    @DisplayName("Bearer 前缀被剥掉后传给 Authenticator")
    void bearerPrefixStripped() throws Exception {
        AtomicReference<Credential> captured = new AtomicReference<>();
        Authenticator authenticator = c -> {
            captured.set(c);
            return Optional.of(Principal.of("u", "s"));
        };

        AuthFilter filter = new AuthFilter(authenticator, (p, c) -> Map.of(),
                CredentialSource.bearer());
        filter.filter(
                request("/api/user", Map.of("Authorization", "Bearer abc.def")),
                r -> ServerResponse.ok().build());

        assertEquals("abc.def", captured.get().token());
    }

    @Test
    @DisplayName("x-web4j-token 作为回退方案")
    void fallbackToWeb4jToken() throws Exception {
        AtomicReference<Credential> captured = new AtomicReference<>();
        Authenticator authenticator = c -> {
            captured.set(c);
            return Optional.of(Principal.of("u", "s"));
        };

        AuthFilter filter = new AuthFilter(authenticator, (p, c) -> Map.of(), CredentialSource.defaults());
        filter.filter(
                request("/api/user", Map.of("x-web4j-token", "tok", "x-web4j-csrf", "csrf-val")),
                r -> ServerResponse.ok().build());

        assertEquals("tok", captured.get().token());
        assertEquals("csrf-val", captured.get().csrf());
    }

    @Test
    @DisplayName("凭证值原样搬到下游头 —— injector 拿得到原始 token")
    void injectorReceivesOriginalCredential() throws Exception {
        Authenticator authenticator = c -> Optional.of(Principal.of("10086", "sess-1"));

        // 默认实现该做的事：把前端来的 token 原样放到下游读的那个头里
        IdentityInjector injector = (p, c) -> {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("x-user-token", c.token());
            h.put("x-user-csrf", c.csrf());
            return h;
        };

        AtomicReference<ServerRequest> seen = new AtomicReference<>();
        AuthFilter filter = new AuthFilter(authenticator, injector, CredentialSource.defaults());

        filter.filter(
                request("/api/user", Map.of(
                        "x-web4j-token", "raw-token-from-cookie",
                        "x-web4j-csrf", "raw-csrf")),
                r -> {
                    seen.set(r);
                    return ServerResponse.ok().build();
                });

        ServerRequest forwarded = seen.get();

        /*
         * 关键断言：值必须一模一样。
         * 网关不做任何签发/改写——它只是把凭证从"前端约定的位置"
         * 搬到"下游约定的位置"。
         */
        assertEquals("raw-token-from-cookie",
                forwarded.headers().firstHeader("x-user-token"));
        assertEquals("raw-csrf",
                forwarded.headers().firstHeader("x-user-csrf"));
    }

    @Test
    @DisplayName("前端用 Authorization Bearer 时，token 同样原样传给注入器")
    void bearerTokenPassedThrough() throws Exception {
        Authenticator authenticator = c -> Optional.of(Principal.of("10086", "sess-1"));
        IdentityInjector injector = (p, c) ->
                Map.of("x-user-token", c.token() == null ? "" : c.token());

        AtomicReference<ServerRequest> seen = new AtomicReference<>();
        AuthFilter filter = new AuthFilter(authenticator, injector, CredentialSource.bearer());

        filter.filter(
                request("/api/user", Map.of("Authorization", "Bearer bearer-token-value")),
                r -> {
                    seen.set(r);
                    return ServerResponse.ok().build();
                });

        assertEquals("bearer-token-value",
                seen.get().headers().firstHeader("x-user-token"));
    }

    @Test
    @DisplayName("COOKIE 来源：从 Cookie 读凭证，不走 Authorization")
    void cookieSourceReadsFromCookie() throws Exception {
        AtomicReference<Credential> seen = new AtomicReference<>();
        Authenticator authenticator = c -> {
            seen.set(c);
            return Optional.of(Principal.of("10086", "sess-1"));
        };

        AuthFilter filter = new AuthFilter(authenticator, (p, c) -> Map.of(),
                CredentialSource.cookie("X-SESSION-ID", "X-CSRF-TOKEN"));

        filter.filter(
                cookieRequest("/api/admin/list", Map.of(
                        "X-SESSION-ID", "cookie-token",
                        "X-CSRF-TOKEN", "cookie-csrf")),
                r -> ServerResponse.ok().build());

        assertEquals("cookie-token", seen.get().token());
        assertEquals("cookie-csrf", seen.get().csrf());
    }

    @Test
    @DisplayName("COOKIE 来源：Header 里的同名值不顶用 —— 必须真在 Cookie 里")
    void cookieSourceIgnoresHeader() throws Exception {
        AtomicReference<Credential> seen = new AtomicReference<>();
        Authenticator authenticator = c -> {
            seen.set(c);
            return Optional.of(Principal.of("1", "s"));
        };

        AuthFilter filter = new AuthFilter(authenticator, (p, c) -> Map.of(),
                CredentialSource.cookie("X-SESSION-ID", null));

        // 同一个名字，但放在请求头里 —— Cookie 方式不该读到，
        // 所以 AuthFilter 会直接 401，authenticator 根本不该被调用
        ServerResponse response = filter.filter(
                request("/api/admin/x", Map.of("X-SESSION-ID", "header-token")),
                r -> ServerResponse.ok().build());

        assertEquals(401, response.statusCode().value(),
                "COOKIE 方式不该从请求头读凭证");
        assertNull(seen.get(), "认证器不该被调用");
    }

    @Test
    @DisplayName("BEARER 来源：只认 Authorization，忽略 x-web4j-token")
    void bearerSourceIgnoresCustomHeader() throws Exception {
        AtomicReference<Credential> seen = new AtomicReference<>();
        Authenticator authenticator = c -> {
            seen.set(c);
            return Optional.of(Principal.of("1", "s"));
        };

        AuthFilter filter = new AuthFilter(authenticator, (p, c) -> Map.of(),
                CredentialSource.bearer());

        filter.filter(
                request("/api/rest/x", Map.of(
                        "Authorization", "Bearer rest-token",
                        "x-web4j-token", "should-be-ignored")),
                r -> ServerResponse.ok().build());

        assertEquals("rest-token", seen.get().token());
    }

    @Test
    @DisplayName("HEADER 来源：读配置的那个头名")
    void headerSourceReadsConfiguredName() throws Exception {
        AtomicReference<Credential> seen = new AtomicReference<>();
        Authenticator authenticator = c -> {
            seen.set(c);
            return Optional.of(Principal.of("1", "s"));
        };

        AuthFilter filter = new AuthFilter(authenticator, (p, c) -> Map.of(),
                CredentialSource.header("x-user-token", null));

        filter.filter(request("/api/app/x", Map.of("x-user-token", "app-token")),
                r -> ServerResponse.ok().build());

        assertEquals("app-token", seen.get().token());
    }

    @Test
    @DisplayName("三种来源各走各的 —— 同一网关里互不干扰")
    void threeSourcesCoexist() throws Exception {
        Authenticator authenticator = c -> c.hasToken()
                ? Optional.of(Principal.of(c.token(), "s"))
                : Optional.empty();
        IdentityInjector injector = (p, c) -> Map.of("x-user-token", c.token());

        AuthFilter admin = new AuthFilter(authenticator, injector,
                CredentialSource.cookie("X-SESSION-ID", null));
        AuthFilter rest = new AuthFilter(authenticator, injector, CredentialSource.bearer());
        AuthFilter app = new AuthFilter(authenticator, injector,
                CredentialSource.header("x-user-token", null));

        AtomicReference<ServerRequest> seenAdmin = new AtomicReference<>();
        AtomicReference<ServerRequest> seenRest = new AtomicReference<>();
        AtomicReference<ServerRequest> seenApp = new AtomicReference<>();

        admin.filter(cookieRequest("/api/admin/x", Map.of("X-SESSION-ID", "admin-tk")),
                r -> { seenAdmin.set(r); return ServerResponse.ok().build(); });
        rest.filter(request("/api/rest/x", Map.of("Authorization", "Bearer rest-tk")),
                r -> { seenRest.set(r); return ServerResponse.ok().build(); });
        app.filter(request("/api/app/x", Map.of("x-user-token", "app-tk")),
                r -> { seenApp.set(r); return ServerResponse.ok().build(); });

        // 三条路由的凭证各来自不同位置，但注入到下游的却是同一个头
        assertEquals("admin-tk", seenAdmin.get().headers().firstHeader("x-user-token"));
        assertEquals("rest-tk", seenRest.get().headers().firstHeader("x-user-token"));
        assertEquals("app-tk", seenApp.get().headers().firstHeader("x-user-token"));
    }
}