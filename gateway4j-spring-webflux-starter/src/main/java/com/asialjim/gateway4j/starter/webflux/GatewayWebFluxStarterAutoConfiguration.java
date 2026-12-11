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
package com.asialjim.gateway4j.starter.webflux;

import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSourceConflictChecker;
import com.asialjim.gateway4j.route.StackConflictFailure;
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.CredentialForwardingInjector;
import com.asialjim.gateway4j.security.IdentityInjector;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.Optional;

/**
 * WebFlux 栈的 starter —— 冲突检测 + 安全缺省。
 *
 * <p>与 WebMVC 版对称，只是检测对方栈的标志类换成了 {@code DispatcherServlet}。
 *
 * @author Asial Jim
 */
@Slf4j
@AutoConfiguration
@ConditionalOnClass(name = "org.springframework.cloud.gateway.route.RouteDefinitionRepository")
public class GatewayWebFluxStarterAutoConfiguration {

    /**
     * 栈冲突检测 —— 同时存在 Servlet 的 DispatcherServlet 就启动失败。
     */
    @Bean
    @ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
    public StackConflictFailure webfluxOnServletStack() {
        return new StackConflictFailure(StackConflictFailure.describe(
                "WebFlux",
                "org.springframework.web.servlet.DispatcherServlet",
                "gateway4j-spring-webflux-starter",
                "gateway4j-spring-webmvc-starter"));
    }

    @Bean
    @ConditionalOnMissingBean
    public RouteSourceConflictChecker routeSourceConflictChecker(List<RouteSource> sources) {
        RouteSourceConflictChecker checker = RouteSourceConflictChecker.of(sources);
        if (log.isDebugEnabled())
            log.debug("[gateway-starter]-装配-路由来源唯一 source={}",
                    checker.resolved().sourceId());
        return checker;
    }

    /** 缺省认证器 —— 拒绝一切，理由见 WebMVC 版 */
    @Bean
    @ConditionalOnMissingBean
    public Authenticator denyAllAuthenticator() {
        log.warn("[gateway-starter]-装配-未提供 Authenticator，所有需要认证的路由将返回 401。");
        return credential -> Optional.empty();
    }

    /**
     * 缺省身份注入器 —— 把凭证原样搬到下游约定的位置。
     *
     * <p>与 WebMVC 版同一个实现。原来是"只抹不写"的安全失败，现在有了真正可用的
     * 默认行为：使用方已经配了 {@code Authenticator} 让网关认得出人，
     * 不该再要求配一个注入器才能把这个人传给下游。
     */
    @Bean
    @ConditionalOnMissingBean
    public IdentityInjector credentialForwardingInjector(
            ObjectProvider<com.asialjim.web4j.Web4jProperties> web4jProperties) {

        com.asialjim.web4j.Web4jProperties w4 =
                web4jProperties.getIfAvailable(com.asialjim.web4j.Web4jProperties::new);
        com.asialjim.web4j.Web4jProperties.Identity id = w4.getIdentity();

        return new CredentialForwardingInjector(
                id.getTokenKey(), id.getCsrfKey(), id.getUserId(), id.getSessionId(), id.all());
    }
}
