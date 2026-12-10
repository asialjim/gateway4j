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

import org.springframework.web.servlet.function.ServerResponse;

/**
 * {@link ServerResponse} 的 body 读取 —— <b>Spring MVC 不提供</b>。
 *
 * <h2>为什么这里是空的</h2>
 *
 * <p>Spring 7 的 {@code ServerResponse} 是纯输出抽象：它没有 body getter，
 * body 在 {@code HandlerFunction} 执行完后由框架交给 {@code HttpMessageConverter} 写出。
 * 过滤器里拿不到它。
 *
 * <p>（早期版本有 {@code ServerResponse.EntityResponse} 可以读 entity，Spring 7 移除了。）
 *
 * <h2>响应加密怎么办</h2>
 *
 * <p>不能用 {@code HandlerFilterFunction} 做，要用 {@code ResponseBodyAdvice}——
 * 它在序列化之后、写出之前介入，能拿到 body 对象并返回替换值。
 *
 * <p>见 {@code com.asialjim.gateway4j.webmvc.advice.RouteAwareEncryptAdvice}：
 * 那个类从 request attribute 里读 {@code RouteSpec}，按路由决定要不要加密。
 *
 * @author Asial Jim
 */
final class ServerResponses {

    private ServerResponses() {
    }

    /**
     * 永远返回 {@code null} —— 见类注释。
     *
     * @deprecated Spring 7 不暴露 {@code ServerResponse} 的 body，改用
     *             {@code ResponseBodyAdvice}
     */
    @Deprecated
    static byte[] bodyOf(ServerResponse response) {
        return null;
    }
}
