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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 错误响应的<b>格式</b>测试。
 *
 * <p>这是硬契约：WebMVC 栈和 WebFlux 栈返回的错误 JSON 必须逐字段一致。
 * 使用方从 WebMVC 切到 WebFlux 时，前端不该改任何代码。
 *
 * <p>所以这里断言的是完整 JSON 字符串，不是"包含某个字段"。
 *
 * @author Asial Jim
 */
class ErrorResponseFormatTest {

    private static final StandardErrorWebExceptionHandler HANDLER = new StandardErrorWebExceptionHandler();

    private static String bodyOf(Throwable ex) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/test").build());

        HANDLER.handle(exchange, ex).block();

        return exchange.getResponse().getBodyAsString().block();
    }

    private static int statusOf(Throwable ex) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/test").build());
        HANDLER.handle(exchange, ex).block();
        return exchange.getResponse().getStatusCode().value();
    }

    @Test
    @DisplayName("404 输出与 WebMVC 栈逐字段一致")
    void notFoundMatchesWebMvc() {
        String body = bodyOf(new ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND));

        assertEquals(
                "{\"success\":\"false\",\"status\":404,\"code\":\"GW.ROUTE.NOT.FOUND\","
                        + "\"message\":\"没有匹配的路由\",\"data\":null}",
                body);
        assertEquals(404, statusOf(new ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND)));
    }

    @Test
    @DisplayName("业务异常的 status / code / message 全部来自异常")
    void businessExceptionCarriesItsOwnCode() {
        BusinessException e = new BusinessException(
                GatewayErrorCode.DECRYPT_FAILED, "密文格式不对");

        String body = bodyOf(e);

        assertEquals(
                "{\"success\":\"false\",\"status\":400,\"code\":\"GW.ENCRYPT.DECRYPT.FAILED\","
                        + "\"message\":\"密文格式不对\",\"data\":null}",
                body);
    }

    @Test
    @DisplayName("未知异常不泄露内部细节 —— 只给通用文案")
    void unknownExceptionDoesNotLeak() {
        String body = bodyOf(new IllegalStateException("数据库密码是 hunter2"));

        // 关键：内部信息一个字都不能出现在响应里
        assertFalse(body.contains("hunter2"), body);
        assertFalse(body.contains("IllegalState"), body);
        assertTrue(body.contains("网关处理请求失败"), body);
        assertTrue(body.contains("\"status\":500"), body);
    }

    @Test
    @DisplayName("message 里的引号被转义 —— 不破坏 JSON 结构")
    void escapesQuotes() {
        String body = bodyOf(new BusinessException(
                GatewayErrorCode.DECRYPT_FAILED, "他说\"不行\""));

        // 转义后仍是合法 JSON（能被解析器接受）
        assertTrue(body.contains("\\\"不行\\\""), body);
    }

    @Test
    @DisplayName("Content-Type 是 application/json")
    void setsJsonContentType() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/test").build());

        HANDLER.handle(exchange, new ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND)).block();

        assertEquals("application/json",
                exchange.getResponse().getHeaders().getContentType().toString());
    }

    @Test
    @DisplayName("405 用网关的通用错误码，不是 404 的")
    void methodNotAllowedUsesGenericCode() {
        String body = bodyOf(new ResponseStatusException(
                org.springframework.http.HttpStatus.METHOD_NOT_ALLOWED));

        assertTrue(body.contains("GW.ROUTE.LOAD.FAILED"), body);
        assertTrue(body.contains("\"status\":405"), body);
    }
}
