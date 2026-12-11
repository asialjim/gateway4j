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

/**
 * 栈冲突的失败标记 —— 只是为了让 Spring 容器创建这个 Bean 时抛异常。
 *
 * <p>两个栈的 starter 各注册一个，检查对方的标志类是否在 classpath 上：
 *
 * <pre>{@code
 * // gateway4j-spring-webmvc-starter 里
 * @Bean
 * @ConditionalOnClass(name = "org.springframework.web.reactive.DispatcherHandler")
 * public StackConflictFailure webmvcOnReactiveClasspath() {
 *     throw new IllegalStateException("...");
 * }
 * }</pre>
 *
 * <p><b>为什么在启动期失败</b>：一个 Spring Boot 应用不可能同时是 Servlet 和 Reactive 栈——
 * Spring Boot 自己也会检测并报错，但那个错误指向"自动配置类冲突"，
 * 使用者要自己推断"我是不是多引了一个 starter"。这里报的错误直接说清是哪两个。
 *
 * @author Asial Jim
 */
public final class StackConflictFailure {

    private final String message;

    public StackConflictFailure(String message) {
        this.message = message;
        throw new IllegalStateException(message);
    }

    public String message() {
        return this.message;
    }

    /**
     * 构造一条能直接看懂的错误信息。
     *
     * @param ownStack    当前 starter 的栈名，如 {@code WebMVC}
     * @param otherMarker 对方栈的标志类
     * @param ownArtifact 当前 starter 的 artifact
     * @param otherArtifact 对方 starter 的 artifact
     * @return 错误信息
     */
    public static String describe(String ownStack, String otherMarker,
                                  String ownArtifact, String otherArtifact) {
        return """
                classpath 上同时存在 WebMVC 和 WebFlux 的 Gateway 依赖。
                %s starter 检测到对方栈的标志类: %s

                一个 Spring Boot 应用只能用一套栈：
                  引了 %s  就不要再引 %s
                """.formatted(ownStack, otherMarker, ownArtifact, otherArtifact);
    }
}
