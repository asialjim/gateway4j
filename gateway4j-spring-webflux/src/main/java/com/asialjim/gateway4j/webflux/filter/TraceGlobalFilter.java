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

import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * traceId 注入 —— 与 WebMVC 的 {@code TraceFilter} 语义一致。
 *
 * <h2>为什么是 GlobalFilter 不是 GatewayFilter</h2>
 *
 * <p>trace 要覆盖<b>所有</b>路由，包括没匹配上的（404 也得能追）。按路由编织的
 * {@code GatewayFilter} 做不到这点。
 *
 * <h2>为什么 order 这么小</h2>
 *
 * <p>traceId 要尽早可用——后续所有日志都得带上它。排在 {@code NettyWriteResponseFilter}
 * 之类的后面，前期的日志就没有 traceId 了。
 *
 * <p>但也不能比 {@code -2}（加密过滤器）更小：加密里也要打带 traceId 的日志。
 * 取 {@code -100}，在两者之间。
 *
 * <h2>MDC 在响应式栈下的问题</h2>
 *
 * <p>{@code MDC.put} 写的是 ThreadLocal。WebFlux 一次请求会跨多个线程（event loop →
 * boundedElastic → event loop），ThreadLocal 传不过去。
 *
 * <p>所以在 {@code doFinally} 里清理，而不是依赖下游自动继承。真正的跨线程 trace
 * 需要 Reactor 的 {@code contextWrite} 或 Micrometer 的 context propagation——
 * 那是使用方接 observability 时该做的事，库不强行绑定。
 *
 * @author Asial Jim
 */
@Slf4j
public class TraceGlobalFilter implements GlobalFilter, Ordered {

    public static final String TRACE_HEADER = "x-trace-id";

    /** 在加密过滤器（-2）之前，在业务过滤器（0 起）之后 */
    public static final int ORDER = -100;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {

        ServerHttpRequest request = exchange.getRequest();
        String traceId = request.getHeaders().getFirst(TRACE_HEADER);

        if (traceId == null || traceId.isBlank())
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        final String finalTraceId = traceId;
        MDC.put(TRACE_HEADER, finalTraceId);

        ServerHttpRequest mutated = request.mutate()
                .header(TRACE_HEADER, finalTraceId)
                .build();

        return chain.filter(exchange.mutate().request(mutated).build())
                .doFinally(signal -> MDC.remove(TRACE_HEADER));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
