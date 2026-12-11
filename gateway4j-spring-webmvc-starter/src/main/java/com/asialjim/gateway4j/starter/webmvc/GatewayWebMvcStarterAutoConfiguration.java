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
package com.asialjim.gateway4j.starter.webmvc;

import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSourceConflictChecker;
import com.asialjim.gateway4j.route.StackConflictFailure;
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.IdentityInjector;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;

/**
 * WebMVC 栈的 starter —— 冲突检测 + 缺省实现。
 *
 * <h2>三类检查</h2>
 *
 * <ul>
 *   <li><b>栈冲突</b>：classpath 上同时有 WebFlux 的 {@code DispatcherHandler}
 *       → 启动失败，直接说清是哪两个 starter</li>
 *   <li><b>路由来源</b>：{@link RouteSource} 数量必须为 1（介质 starter 互斥）</li>
 *   <li><b>缺省 SPI</b>：没提供 {@link Authenticator} / {@link IdentityInjector} 时
 *       注册"全部拒绝" / "全部抹掉"的安全缺省</li>
 * </ul>
 *
 * <h2>为什么缺省 Authenticator 是"拒绝一切"</h2>
 *
 * <p>没配认证器时，如果默认放行，任何 {@code auth: true} 的路由都成了公开接口——
 * 一个配置遗漏就变成安全漏洞。
 *
 * <p>默认拒绝，效果是：所有 {@code auth: true} 的路由返回 401。启动是成功的，
 * 但受保护的路由不可用——这个失败是显式的、指向明确的（"没人能登录"比"谁都能进"好排查得多）。
 *
 * @author Asial Jim
 */
@Slf4j
@AutoConfiguration
@ConditionalOnClass(name = "org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange")
public class GatewayWebMvcStarterAutoConfiguration {

    /**
     * 栈冲突检测 —— 同时存在 WebFlux 的 DispatcherHandler 就启动失败。
     *
     * <p>一个 Spring Boot 应用不可能同时是 Servlet 和 Reactive 栈。Spring Boot 自己
     * 也会报错，但那个错误指向"自动配置类冲突"，使用者要自己推断"我是不是多引了一个 starter"。
     * 这里报的错误直接说清是哪两个 artifact。
     */
    @Bean
    @ConditionalOnClass(name = "org.springframework.web.reactive.DispatcherHandler")
    public StackConflictFailure webmvcOnReactiveStack() {
        return new StackConflictFailure(StackConflictFailure.describe(
                "WebMVC",
                "org.springframework.web.reactive.DispatcherHandler",
                "gateway4j-spring-webmvc-starter",
                "gateway4j-spring-webflux-starter"));
    }

    /**
     * 路由来源唯一性检查。
     *
     * <p>Spring 会因为多个 {@code RouteSource} Bean 而在 {@code RouteLoader} 的构造器
     * 注入处报 "expected single matching bean"——那个信息要人自己推断原因。这里提前报。
     */
    @Bean
    @ConditionalOnMissingBean
    public RouteSourceConflictChecker routeSourceConflictChecker(List<RouteSource> sources) {
        RouteSourceConflictChecker checker = RouteSourceConflictChecker.of(sources);

        if (log.isDebugEnabled())
            log.debug("[gateway-starter]-装配-路由来源唯一 source={}",
                    checker.resolved().sourceId());

        return checker;
    }

    /**
     * 缺省认证器 —— <b>拒绝一切</b>。
     *
     * <p>没配 {@link Authenticator} 时，所有 {@code auth: true} 的路由返回 401。
     *
     * <p>为什么不默认放行：一个配置遗漏（漏注册 Bean）会把受保护接口变成公开接口，
     * 而这种漏洞不会在测试里暴露——测试通常用 mock 认证器，跑得通。
     */
    @Bean
    @ConditionalOnMissingBean
    public Authenticator denyAllAuthenticator() {
        log.warn("[gateway-starter]-装配-未提供 Authenticator，所有需要认证的路由将返回 401。"
                + "如果你确实不需要认证，请把路由配成 auth: false。");
        return credential -> java.util.Optional.empty();
    }

    /**
     * 缺省身份注入器 —— 只抹掉客户端伪造的身份头，不写入新的。
     *
     * <p>没配 {@link IdentityInjector} 时，{@code auth: true} 的路由无法注入身份，
     * 但至少保证客户端伪造的 {@code x-user-id} 会被抹掉。
     *
     * <p>这是"安全失败"：下游拿不到身份（可能报 401 或 403），但不会拿到假身份。
     */
    @Bean
    @ConditionalOnMissingBean
    public IdentityInjector eraseOnlyIdentityInjector() {
        log.warn("[gateway-starter]-装配-未提供 IdentityInjector，只抹身份头不注入。"
                + "下游将拿不到身份信息。");
        return IdentityInjector.eraseOnly(List.of(
                "x-user-id", "x-session-id", "x-timestamp", "x-nonce", "x-sign"));
    }
}
