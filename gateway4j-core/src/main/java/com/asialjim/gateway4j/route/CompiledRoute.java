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
package com.asialjim.gateway4j.route;

import java.util.Objects;

/**
 * {@link RouteSpec} + 编译好的 {@link RoutePattern}。
 *
 * <p>{@code RouteLoader} 加载时编译一次，请求路径上直接复用——这样每次匹配只做一次正则，
 * 不做字符串解析。
 *
 * <p>原始 {@code RouteSpec} 保持不可变，编译结果单独持有，两者一起构成"可执行的路由"。
 *
 * @param spec    原始声明
 * @param pattern 编译后的路径模式
 * @author Asial Jim
 */
public record CompiledRoute(RouteSpec spec, RoutePattern pattern) {

    public CompiledRoute {
        Objects.requireNonNull(spec, "spec 不能为空");
        Objects.requireNonNull(pattern, "pattern 不能为空");
    }

    public static CompiledRoute of(RouteSpec spec) {
        return new CompiledRoute(spec, RoutePattern.compile(spec.path()));
    }

    public boolean matches(String requestPath) {
        return this.pattern.matches(requestPath);
    }

    public String name() {
        return this.spec.name();
    }
}
