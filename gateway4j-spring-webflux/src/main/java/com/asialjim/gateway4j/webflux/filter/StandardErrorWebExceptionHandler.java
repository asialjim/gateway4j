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
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * 错误响应兜底 —— 覆盖 {@code GlobalFilter} 到不了的地方。
 *
 * <h2>为什么 GlobalFilter 不够</h2>
 *
 * <p>{@link ErrorHandlingGlobalFilter} 只在<b>匹配到路由之后</b>才执行。没匹配到路由的
 * 请求（404）走的是另一条路：SCC 的 {@code RoutePredicateHandlerMapping} 抛
 * {@code ResponseStatusException(404)}，由 Boot 的 {@code ErrorWebExceptionHandler} 处理。
 *
 * <p>实测：只加 {@code GlobalFilter} 时，404 返回的还是 SCC 的原始格式：
 * <pre>
 * {"timestamp":"...","path":"/nope","status":404,"error":"Not Found","requestId":"..."}
 * </pre>
 *
 * <p>而 WebMVC 栈返回的是 {@code standard4j} 的 {@code Result}。两个栈格式必须一致。
 *
 * <h2>为什么 order 最高</h2>
 *
 * <p>Boot 自带 {@code DefaultErrorWebExceptionHandler}（order 接近
 * {@code LOWEST_PRECEDENCE}）。排在它前面才能截住。
 *
 * @author Asial Jim
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
public class StandardErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {

        ServerHttpResponse response = exchange.getResponse();

        // 已经开始写 body 就改不了
        if (response.isCommitted()) {
            log.warn("[gateway]-webflux-错误响应已提交，无法改写 path={}",
                    exchange.getRequest().getPath(), ex);
            return Mono.error(ex);
        }

        int status;
        ResCode resCode;
        String message;

        if (ex instanceof BusinessException be) {
            status = be.getStatus();
            resCode = be.resCode();
            message = be.getMessage();

        } else if (ex instanceof ResponseStatusException rse) {
            /*
             * 404 / 405 这类框架异常：状态码取自异常，业务码用网关的。
             *
             * 不把 rse.getReason() 直接给客户端——它可能是内部信息。
             */
            status = rse.getStatusCode().value();
            resCode = status == 404
                    ? GatewayErrorCode.ROUTE_NOT_FOUND
                    : GatewayErrorCode.ROUTE_LOAD_FAILED;
            message = status == 404 ? "没有匹配的路由" : "网关处理请求失败";

            if (log.isDebugEnabled())
                log.debug("[gateway]-webflux-错误响应-框架 status={} path={}",
                        status, exchange.getRequest().getPath());

        } else {
            status = 500;
            resCode = GatewayErrorCode.ROUTE_LOAD_FAILED;
            message = "网关处理请求失败";
            log.error("[gateway]-webflux-错误响应-系统 path={}",
                    exchange.getRequest().getPath(), ex);
        }

        response.setStatusCode(HttpStatusCode.valueOf(status));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        byte[] json = toJson(status, resCode.getCode(), message);
        DataBuffer buffer = response.bufferFactory().wrap(json);

        return response.writeWith(Mono.just(buffer));
    }

    /**
     * 手工拼 JSON —— 不依赖序列化器。
     *
     * <p>错误响应是最后一道防线，不能因为使用方没配 Jackson 就变成空响应。
     * 字段名与 {@code standard4j} 的 {@code Result} 一致。
     */
    private static byte[] toJson(int status, String code, String message) {
        String json = """
                {"success":"false","status":%d,"code":"%s","message":"%s","data":null}"""
                .formatted(status, escape(code), escape(message));
        return json.getBytes(StandardCharsets.UTF_8);
    }

    /** JSON 字符串转义 —— 只处理会破坏结构的字符 */
    private static String escape(String s) {
        if (s == null)
            return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
