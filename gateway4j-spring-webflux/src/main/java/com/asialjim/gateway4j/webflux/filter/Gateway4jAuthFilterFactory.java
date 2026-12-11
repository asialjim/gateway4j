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
package com.asialjim.gateway4j.webflux.filter;

import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.Credential;
import com.asialjim.gateway4j.security.IdentityInjector;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 认证过滤器工厂 —— 对应 {@code RouteDefinitionConverter.AUTH_FILTER}。
 *
 * <h2>响应式栈下的关键：切线程</h2>
 *
 * <p>{@link Authenticator#authenticate} 是同步接口，它可能查 Redis / 数据库。
 * <b>绝不能在 event loop 上直接调</b>——阻塞会拖垮整台网关。
 *
 * <p>所以用 {@link Authenticator#async} 包一层，切到 {@code boundedElastic}：
 * <pre>{@code
 * Mono.fromFuture(Authenticator.async(authenticator, credential, boundedElastic))
 * }</pre>
 *
 * <p>这是 WebMVC 栈不需要、WebFlux 栈必须做的事——WebMVC 每请求一个虚拟线程，
 * 阻塞自动 unmount；WebFlux 的 event loop 只有 CPU 核数个线程，堵住就全站卡死。
 *
 * @author Asial Jim
 */
@Slf4j
public class Gateway4jAuthFilterFactory
        extends AbstractGatewayFilterFactory<Gateway4jAuthFilterFactory.Config> {

    public static final String NAME = "Gateway4jAuth";

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String AUTHORIZATION = "Authorization";

    private final Authenticator authenticator;
    private final IdentityInjector identityInjector;

    public Gateway4jAuthFilterFactory(Authenticator authenticator, IdentityInjector identityInjector) {
        super(Config.class);
        this.authenticator = authenticator;
        this.identityInjector = identityInjector;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {

            Credential credential = extract(exchange.getRequest());

            if (!credential.hasToken())
                return unauthorized(exchange, "未提供会话令牌");

            /*
             * 关键：subscribeOn(boundedElastic)。
             *
             * Authenticator 是同步接口，可能查 Redis / 数据库。在 event loop 上直接调
             * 会堵住载体线程——event loop 只有 CPU 核数个线程，堵住就全站卡死。
             * subscribeOn 把这个阻塞调用切到 boundedElastic 池上执行。
             *
             * 不用 core 的 Authenticator.async(...)：那个方法收 Executor，
             * 而 Schedulers.boundedElastic() 是 Scheduler，得先 createWorker() 包一层。
             * Mono.fromCallable + subscribeOn 是更直接的写法。
             */
            return Mono
                    .fromCallable(() -> this.authenticator.authenticate(credential))
                    .subscribeOn(Schedulers.boundedElastic())
                    .flatMap(principal -> principal
                            .map(p -> chain.filter(inject(exchange, this.identityInjector.inject(p))))
                            .orElseGet(() -> unauthorized(exchange, "登录状态已失效，请重新登录")))
                    .onErrorResume(e -> {
                        log.warn("[gateway]-webflux-认证异常 path={}",
                                exchange.getRequest().getPath(), e);
                        return unauthorized(exchange, "认证服务异常");
                    });
        };
    }

    @Override
    public String name() {
        return NAME;
    }

    private Credential extract(ServerHttpRequest request) {
        String auth = request.getHeaders().getFirst(AUTHORIZATION);

        if (auth != null && auth.startsWith(BEARER_PREFIX))
            return Credential.ofToken(auth.substring(BEARER_PREFIX.length()).trim(),
                    request.getHeaders().getFirst("x-web4j-csrf"));

        String token = request.getHeaders().getFirst("x-web4j-token");
        if (token != null && !token.isBlank())
            return Credential.ofToken(token, request.getHeaders().getFirst("x-web4j-csrf"));

        return Credential.ofToken(null);
    }

    private ServerWebExchange inject(ServerWebExchange exchange, Map<String, String> headers) {
        if (headers == null || headers.isEmpty())
            return exchange;

        // 先收集要删、要写的，再一次性 mutate —— LinkedHashMap 保证先删后写
        return exchange.mutate()
                .request(request -> request.headers(h -> headers.forEach((name, value) -> {
                    if (value == null)
                        h.remove(name);
                    else
                        h.set(name, value);
                })))
                .build();
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("status", 401);
        body.put("code", "W4J.SESSION.LOGIN.REQUIRED");
        body.put("message", message);
        body.put("data", null);

        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().add("Content-Type", "application/json;charset=UTF-8");

        return exchange.getResponse().writeWith(Mono.just(
                exchange.getResponse().bufferFactory()
                        .wrap(toJson(body).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    }

    /** 极简 JSON —— 只有固定几个字段，不值得引序列化器 */
    private static String toJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":");
            Object v = e.getValue();
            if (v == null) sb.append("null");
            else if (v instanceof Number) sb.append(v);
            else sb.append('"').append(v).append('"');
        }
        return sb.append('}').toString();
    }

    /** 无参数过滤器 */
    public static class Config {
    }
}
