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

import com.asialjim.gateway4j.error.GatewayErrorCode;
import com.asialjim.standard4j.exception.BusinessException;
import com.asialjim.standard4j.exception.ResCode;
import com.asialjim.standard4j.result.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * 异常兜底 —— 与 WebMVC 的 {@code GlobalExceptionFilter} 输出格式一致。
 *
 * <h2>为什么不用 SCC 自带的 ErrorWebExceptionHandler</h2>
 *
 * <p>SCC 默认返回的是它自己的错误结构：
 * <pre>
 * {"timestamp":"...","path":"/x","status":500,"error":"Internal Server Error","message":"...","requestId":"..."}
 * </pre>
 *
 * <p>而 WebMVC 栈返回的是 {@code standard4j} 的 {@link Result}：
 * <pre>
 * {"success":"false","status":401,"code":"W4J.SESSION.LOGIN.REQUIRED","message":"...","data":null}
 * </pre>
 *
 * <p><b>同一个网关产品，两个栈的错误响应格式必须一致</b>——否则使用方从 WebMVC
 * 切到 WebFlux 时，前端的错误处理全部要改。
 *
 * <h2>order 最小的意义</h2>
 *
 * <p>比所有过滤器都靠前，这样整条链（含 {@code NettyRoutingFilter}）抛出的异常
 * 都会经过这里。取 {@code -1000}——比 trace（{@code -100}）和加密（{@code -2}）都小。
 *
 * <h2>响应已提交时怎么办</h2>
 *
 * <p>如果上游已经开始写响应体（字节已经发出去了），就没法改成错误页了。
 * 这种情况只能把异常继续抛给外层——让 Netty 断连接，客户端看到的是截断的响应，
 * 比"看起来正常但内容错乱"好。
 *
 * @author Asial Jim
 */
@Slf4j
public class ErrorHandlingGlobalFilter implements GlobalFilter, Ordered {

    /** 最外层 —— 整条链的异常都要兜住 */
    public static final int ORDER = -1000;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return chain.filter(exchange)
                .onErrorResume(e -> handle(exchange, e));
    }

    private Mono<Void> handle(ServerWebExchange exchange, Throwable e) {

        ServerHttpResponse response = exchange.getResponse();

        // 已经写了 body 就改不了——只能让连接断掉
        if (response.isCommitted()) {
            log.warn("[gateway]-webflux-异常-响应已提交，无法改写 path={}",
                    exchange.getRequest().getPath(), e);
            return Mono.error(e);
        }

        int status;
        ResCode resCode;
        String message;

        if (e instanceof BusinessException be) {
            status = be.getStatus();
            resCode = be.resCode();
            message = be.getMessage();
            log.debug("[gateway]-webflux-异常-业务 {} path={}",
                    message, exchange.getRequest().getPath());

        } else {
            // 不泄露内部细节——只给通用文案，细节进日志
            status = 500;
            resCode = GatewayErrorCode.ROUTE_LOAD_FAILED;
            message = "网关处理请求失败";
            log.error("[gateway]-webflux-异常-系统 path={} method={}",
                    exchange.getRequest().getPath(), exchange.getRequest().getMethod(), e);
        }

        response.setStatusCode(org.springframework.http.HttpStatusCode.valueOf(status));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        byte[] json = toJson(Result.fail(status, resCode.getCode(), message));
        DataBuffer buffer = response.bufferFactory().wrap(json);

        return response.writeWith(Mono.just(buffer));
    }

    /**
     * 手工拼 JSON —— 不依赖具体的序列化器。
     *
     * <p>网关的错误响应是最后一道防线，不能因为"使用方没配 Jackson"就 500 变成
     * 空响应。字段名与 {@code standard4j} 的 {@code Result} 保持一致。
     */
    private static byte[] toJson(Result<?> result) {
        String json = """
                {"success":"%s","status":%d,"code":"%s","message":"%s","data":null}"""
                .formatted(
                        String.valueOf(result.success()),
                        result.status(),
                        escape(result.code()),
                        escape(result.message()));
        return json.getBytes(StandardCharsets.UTF_8);
    }

    /** JSON 字符串转义 —— 只处理会破坏 JSON 结构的字符 */
    private static String escape(String s) {
        if (s == null)
            return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
