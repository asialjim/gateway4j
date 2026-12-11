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
package com.asialjim.gateway4j.webmvc.config;

import com.asialjim.gateway4j.encrypt.RequestDecryptor;
import com.asialjim.gateway4j.encrypt.ResponseEncryptor;
import com.asialjim.gateway4j.route.RouteLoader;
import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSourceConflictChecker;
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.CredentialForwardingInjector;
import com.asialjim.gateway4j.security.IdentityInjector;
import com.asialjim.gateway4j.webmvc.error.GatewayErrorController;
import com.asialjim.gateway4j.webmvc.filter.RouteFilterChain;
import com.asialjim.gateway4j.webmvc.filter.RouteResponseEncryptFilter;
import com.asialjim.gateway4j.webmvc.handler.DynamicRouteFunction;
import com.asialjim.web4j.Web4jProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;

/**
 * WebMVC 适配层的自动配置。
 *
 * <p>装配链：
 * <pre>
 *   RouteSource（介质模块提供）
 *        ↓
 *   RouteLoader（加载 + 原子替换 + 通知）
 *        ↓
 *   RouteFilterChain（按路由编织过滤器）
 *        ↓
 *   DynamicRouteFunction（RouterFunction，每次请求读快照）
 * </pre>
 *
 * @author Asial Jim
 */
@Slf4j
@AutoConfiguration(before = org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration.class)
@ConditionalOnClass(name = "org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange")
@EnableConfigurationProperties(GatewayWebMvcProperties.class)
public class GatewayWebMvcAutoConfiguration {

    /**
     * 路由加载器。
     *
     * <p>启动时同步加载一次（路由错了就别启动），然后自动订阅或轮询。
     * {@code destroyMethod = "close"} 让 Spring 在容器关闭时停掉轮询线程。
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public RouteLoader routeLoader(RouteSourceConflictChecker conflictChecker,
                                   GatewayWebMvcProperties properties) {
        // 通过 checker 拿 RouteSource，而不是直接注入 RouteSource。
        //
        // 直接注入 List<RouteSource> / RouteSource 时，Spring 会在"有多个候选 Bean"时
        // 报 "expected single matching bean"，那个错误指向本方法的参数，使用者要自己
        // 推断"我是不是多引了一个介质 starter"。走 checker 就能给出明确的信息。
        RouteSource routeSource = conflictChecker.resolved();

        RouteLoader loader = new RouteLoader(
                routeSource,
                com.asialjim.gateway4j.route.RouteValidator.standard(),
                properties.getPolling().toPolicy());

        loader.start();

        log.debug("[gateway]-装配-路由加载器已启动 source={} count={} version={}",
                routeSource.sourceId(), loader.current().size(), loader.current().version());

        return loader;
    }

    /**
     * 错误响应 —— 让 WebMVC 栈的格式与 WebFlux 栈一致。
     *
     * <p>没有它时，未匹配路由的 404 走 Boot 的默认错误页，返回
     * {@code {"timestamp","status","error","path"}}；有它之后返回
     * {@code standard4j} 的 {@code Result}，与 WebFlux 栈逐字段相同。
     */
    @Bean
    @ConditionalOnMissingBean
    public GatewayErrorController gatewayErrorController() {
        return new GatewayErrorController();
    }

    /**
     * 默认的身份注入器 —— 把凭证原样搬到下游约定的位置。
     *
     * <p>使用方可以自己提供 {@link IdentityInjector} Bean 覆盖它（比如要额外签一个
     * 防篡改标记）。没提供时用这个：凭证值不变，只换位置。
     */
    @Bean
    @ConditionalOnMissingBean
    public IdentityInjector identityInjector(ObjectProvider<Web4jProperties> web4jProperties) {
        Web4jProperties w4 = web4jProperties.getIfAvailable(Web4jProperties::new);
        Web4jProperties.Identity id = w4.getIdentity();

        return new CredentialForwardingInjector(
                id.getTokenKey(),
                id.getCsrfKey(),
                id.getUserId(),
                id.getSessionId(),
                id.all());
    }

    /**
     * 过滤器编织器。
     *
     * <p>加解密器和身份注入器都是可选的——没配时对应层原样透传。
     */
    @Bean
    @ConditionalOnMissingBean
    public RouteFilterChain routeFilterChain(Authenticator authenticator,
                                             IdentityInjector identityInjector,
                                             GatewayWebMvcProperties properties,
                                             ObjectProvider<RequestDecryptor> decryptors,
                                             ObjectProvider<Web4jProperties> web4jProperties) {
        List<RequestDecryptor> ds = decryptors.orderedStream().toList();

        if (log.isDebugEnabled())
            log.debug("[gateway]-装配-过滤器链 decryptors={}", ds.size());

        /*
         * 这里不传 ResponseEncryptor —— 响应加密不在 HandlerFunction 链上，
         * 由上方的 FilterRegistrationBean<RouteResponseEncryptFilter> 承担。
         * 原因见 RouteFilterChain 的类注释。
         */
        /*
         * 身份头来自 web4j 的配置，不是网关自己的。
         *
         * 理由：下游服务读哪个头当"当前用户"是使用方的既有约定，
         * web4j 是这套约定的归属地——网关只是照着往下传。
         * 两处各配一份必然会不一致。
         *
         * 用 ObjectProvider 而不是直接注入：使用方可能只引了 gateway4j 而没引
         * web4j 的 starter。那种情况下 Web4jProperties Bean 不存在，
         * 直接注入会让网关起不来——用默认值（与 LogCons 同名）即可。
         */
        Web4jProperties w4 = web4jProperties.getIfAvailable(Web4jProperties::new);

        if (web4jProperties.getIfAvailable() == null)
            log.debug("[gateway]-装配-未找到 Web4jProperties，身份头用默认值 {}",
                    w4.getIdentity().all());

        return new RouteFilterChain(
                authenticator,
                identityInjector,
                List.copyOf(w4.getIdentity().all()),
                ds);
    }

    /**
     * 动态路由 —— 容器里的唯一一个 {@link RouterFunction}。
     *
     * <p>Spring MVC 的 {@code RouterFunctionMapping} 会在启动时把它注册进 handler 映射表，
     * 之后每次请求都会调 {@code route()}——这就是热更新能生效的原因。
     */
    /**
     * 响应加密过滤器。
     *
     * <p>用 Servlet Filter 而不是 {@code ResponseBodyAdvice} 或
     * {@code HandlerFilterFunction}——原因见 {@link RouteResponseEncryptFilter} 的类注释。
     *
     * <p>用 {@code FilterRegistrationBean} 注册并设 order：必须在 DispatcherServlet
     * <b>之前</b>（Filter 天然如此），且要在其它业务 Filter 之后（这样它包住完整的处理链）。
     */
    @Bean
    @ConditionalOnMissingBean
    public FilterRegistrationBean<RouteResponseEncryptFilter> routeResponseEncryptFilter(
            ObjectProvider<ResponseEncryptor> encryptors) {
        List<ResponseEncryptor> list = encryptors.orderedStream().toList();

        FilterRegistrationBean<RouteResponseEncryptFilter> registration =
                new FilterRegistrationBean<>(new RouteResponseEncryptFilter(list));
        registration.addUrlPatterns("/*");
        registration.setOrder(Ordered.LOWEST_PRECEDENCE - 100);
        registration.setName("gateway4jResponseEncrypt");

        if (!list.isEmpty())
            log.debug("[gateway]-装配-响应加密过滤器 encryptors={}", list.size());

        return registration;
    }

    @Bean
    @ConditionalOnMissingBean(name = "dynamicRouteFunction")
    public RouterFunction<ServerResponse> dynamicRouteFunction(RouteLoader routeLoader,
                                                               RouteFilterChain filterChain,
                                                               ProxyExchange proxyExchange) {
        log.debug("[gateway]-装配-动态路由函数已注册");
        return new DynamicRouteFunction(routeLoader, filterChain, proxyExchange);
    }
}
