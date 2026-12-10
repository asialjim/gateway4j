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

/**
 * {@link AuthFilter} 的认证与身份注入行为。
 */
class AuthFilterTest {

    private static ServerRequest request(String path, Map<String, String> headers) {
        MockHttpServletRequest servlet = new MockHttpServletRequest("GET", path);
        headers.forEach(servlet::addHeader);
        return ServerRequest.create(servlet, List.of());
    }

    @Test
    @DisplayName("没带凭证时返回 401")
    void noCredential() throws Exception {
        AuthFilter filter = new AuthFilter(
                c -> Optional.empty(),
                p -> Map.of());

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
                p -> Map.of());

        ServerResponse response = filter.filter(
                request("/api/user", Map.of("x-web4j-token", "bad-token")),
                r -> ServerResponse.ok().build());

        assertEquals(401, response.statusCode().value());
    }

    @Test
    @DisplayName("认证通过时把注入头应用到转发请求")
    void injectsHeaders() throws Exception {
        Authenticator authenticator = c -> Optional.of(Principal.of("10086", "sess-1"));
        IdentityInjector injector = p -> {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("x-user-id", null);          // 先删
            h.put("x-user-id", p.userid());    // 再写
            return h;
        };

        AtomicReference<ServerRequest> seen = new AtomicReference<>();
        AuthFilter filter = new AuthFilter(authenticator, injector);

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

        AuthFilter filter = new AuthFilter(authenticator, p -> Map.of());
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

        AuthFilter filter = new AuthFilter(authenticator, p -> Map.of());
        filter.filter(
                request("/api/user", Map.of("x-web4j-token", "tok", "x-web4j-csrf", "csrf-val")),
                r -> ServerResponse.ok().build());

        assertEquals("tok", captured.get().token());
        assertEquals("csrf-val", captured.get().csrf());
    }
}
