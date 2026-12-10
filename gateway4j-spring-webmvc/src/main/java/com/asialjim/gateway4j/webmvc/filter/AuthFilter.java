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
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 用户认证 + 身份注入。
 *
 * <h2>流程</h2>
 *
 * <pre>
 *   ① 从请求提取凭证（Bearer / Cookie / 自定义头）
 *   ② Authenticator.authenticate(...) —— 验签在前，查介质在后
 *   ③ 认证失败 → 401
 *   ④ 认证通过 → IdentityInjector.inject(principal) → 应用到转发请求
 * </pre>
 *
 * <h2>为什么先删再写</h2>
 *
 * <p>见 {@link IdentityInjector} 的说明。客户端传来的 {@code x-user-id} 必须先抹掉，
 * 否则下游无法区分"网关认证过的身份"和"客户端伪造的头"。
 *
 * <p>{@link IdentityInjector#inject} 返回的 Map 里 {@code null} 值表示删除该头。
 * 这里用 {@link LinkedHashMap} 保证插入顺序：删除项排在写入项之前。
 *
 * @author Asial Jim
 */
@Slf4j
public final class AuthFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    public static final String BEARER_PREFIX = "Bearer ";
    public static final String AUTHORIZATION = "Authorization";

    private final Authenticator authenticator;
    private final IdentityInjector identityInjector;

    public AuthFilter(Authenticator authenticator, IdentityInjector identityInjector) {
        this.authenticator = Objects.requireNonNull(authenticator);
        this.identityInjector = Objects.requireNonNull(identityInjector);
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {

        Credential credential = extract(request);

        if (!credential.hasToken()) {
            if (log.isDebugEnabled())
                log.debug("[gateway]-认证-未带凭证 path={}", request.path());
            return unauthorized("未提供会话令牌");
        }

        Optional<Principal> principal = this.authenticator.authenticate(credential);

        if (principal.isEmpty()) {
            if (log.isDebugEnabled())
                log.debug("[gateway]-认证-失败 path={}", request.path());
            return unauthorized("登录状态已失效，请重新登录");
        }

        Principal p = principal.get();

        if (log.isDebugEnabled())
            log.debug("[gateway]-认证-成功 userid={} sessionId={} path={}",
                    p.effectiveSubject(), p.sessionId(), request.path());

        return next.handle(inject(request, this.identityInjector.inject(p)));
    }

    /**
     * 从请求提取凭证。
     *
     * <p>优先 {@code Authorization: Bearer <token>}，回退到 {@code x-web4j-token} 头。
     * 两个都支持是为了兼容"前端主动设置 header"和"标准 Bearer"两种风格。
     */
    private Credential extract(ServerRequest request) {
        String auth = request.headers().firstHeader(AUTHORIZATION);

        if (auth != null && auth.startsWith(BEARER_PREFIX))
            return Credential.ofToken(auth.substring(BEARER_PREFIX.length()).trim(), csrfOf(request));

        String token = request.headers().firstHeader("x-web4j-token");
        if (token != null && !token.isBlank())
            return Credential.ofToken(token, csrfOf(request));

        return Credential.ofToken(null);
    }

    private String csrfOf(ServerRequest request) {
        return request.headers().firstHeader("x-web4j-csrf");
    }

    /**
     * 把注入头应用到请求上。
     *
     * <p>{@code value == null} → 删除该头；否则设置。
     * {@link LinkedHashMap} 的顺序保证"先删后写"。
     */
    static ServerRequest inject(ServerRequest request, Map<String, String> headers) {
        if (headers == null || headers.isEmpty())
            return request;

        return ServerRequest.from(request)
                .headers(h -> headers.forEach((name, value) -> {
                    if (value == null)
                        h.remove(name);
                    else
                        h.set(name, value);
                }))
                .build();
    }

    private static ServerResponse unauthorized(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("status", 401);
        body.put("code", "W4J.SESSION.LOGIN.REQUIRED");
        body.put("message", message);
        body.put("data", null);

        return ServerResponse.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
