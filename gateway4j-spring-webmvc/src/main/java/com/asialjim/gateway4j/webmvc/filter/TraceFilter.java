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

import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.UUID;

/**
 * 链路追踪 —— 生成或透传 traceId。
 *
 * <p>请求头里没有 {@link #TRACE_HEADER} 就生成一个，有就沿用（上游可能是另一个网关）。
 * 生成后：
 * <ul>
 *   <li>写进 MDC —— 后续日志自动带上</li>
 *   <li>注入到转发的请求头 —— 下游继续沿用同一个 id</li>
 * </ul>
 *
 * @author Asial Jim
 */
@Slf4j
public final class TraceFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    public static final String TRACE_HEADER = "x-trace-id";

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {
        String traceId = request.headers().firstHeader(TRACE_HEADER);

        if (traceId == null || traceId.isBlank())
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        MDC.put(TRACE_HEADER, traceId);
        try {
            ServerRequest mutated = ServerRequest.from(request)
                    .header(TRACE_HEADER, traceId)
                    .build();
            return next.handle(mutated);
        } finally {
            MDC.remove(TRACE_HEADER);
        }
    }
}
