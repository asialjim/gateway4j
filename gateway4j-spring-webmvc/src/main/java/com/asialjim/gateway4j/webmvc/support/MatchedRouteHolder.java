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
package com.asialjim.gateway4j.webmvc.support;

import com.asialjim.gateway4j.route.RouteSpec;

/**
 * 把"本次请求命中了哪条路由"从 {@code DynamicRouteFunction} 传到
 * {@code ResponseBodyAdvice}。
 *
 * <h2>为什么需要这个</h2>
 *
 * <p>{@code HandlerFilterFunction} 能拿到 {@code RouteSpec}，但它看不到响应体；
 * {@code ResponseBodyAdvice} 能看到 body，但它不知道当前请求走的是哪条路由。
 *
 * <p>两者之间需要一个传递通道——用 request attribute：{@code DynamicRouteFunction}
 * 匹配成功时写入，advice 在写出前读取。
 *
 * <h2>为什么用 attribute 而不是 ThreadLocal</h2>
 *
 * <p>虚拟线程下 ThreadLocal 不会串（每个请求一个线程），但 {@code ResponseBodyAdvice}
 * 的执行线程不保证与 {@code HandlerFunction} 相同——Spring MVC 可能切到
 * 异步处理。request attribute 是"跟着请求走"的，可靠。
 *
 * @author Asial Jim
 */
public final class MatchedRouteHolder {

    /** attribute 名，带命名空间前缀避免与业务冲突 */
    public static final String ATTRIBUTE = "com.asialjim.gateway4j.matchedRoute";

    private MatchedRouteHolder() {
    }

    public static void set(jakarta.servlet.http.HttpServletRequest request, RouteSpec spec) {
        request.setAttribute(ATTRIBUTE, spec);
    }

    public static RouteSpec get(jakarta.servlet.http.HttpServletRequest request) {
        Object value = request.getAttribute(ATTRIBUTE);
        return value instanceof RouteSpec spec ? spec : null;
    }
}
