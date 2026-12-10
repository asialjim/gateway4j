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
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.IdentityInjector;
import com.asialjim.gateway4j.webmvc.filter.RouteFilterChain;
import com.asialjim.gateway4j.webmvc.handler.DynamicRouteFunction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange;
import org.springframework.context.annotation.Bean;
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
@AutoConfiguration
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
    public RouteLoader routeLoader(RouteSource routeSource,
                                   GatewayWebMvcProperties properties) {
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
                                             ObjectProvider<ResponseEncryptor> encryptors) {
        List<RequestDecryptor> ds = decryptors.orderedStream().toList();
        List<ResponseEncryptor> es = encryptors.orderedStream().toList();

        if (log.isDebugEnabled())
            log.debug("[gateway]-装配-过滤器链 decryptors={} encryptors={}",
                    ds.size(), es.size());

        return new RouteFilterChain(
                authenticator,
                identityInjector,
                properties.getIdentity().getHeaders(),
                ds,
                es);
    }

    /**
     * 动态路由 —— 容器里的唯一一个 {@link RouterFunction}。
     *
     * <p>Spring MVC 的 {@code RouterFunctionMapping} 会在启动时把它注册进 handler 映射表，
     * 之后每次请求都会调 {@code route()}——这就是热更新能生效的原因。
     */
    @Bean
    @ConditionalOnMissingBean(name = "dynamicRouteFunction")
    public RouterFunction<ServerResponse> dynamicRouteFunction(RouteLoader routeLoader,
                                                               RouteFilterChain filterChain,
                                                               ProxyExchange proxyExchange) {
        log.debug("[gateway]-装配-动态路由函数已注册");
        return new DynamicRouteFunction(routeLoader, filterChain, proxyExchange);
    }
}
