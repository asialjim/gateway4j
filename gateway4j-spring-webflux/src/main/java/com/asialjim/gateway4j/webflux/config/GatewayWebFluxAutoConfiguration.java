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
package com.asialjim.gateway4j.webflux.config;

import com.asialjim.gateway4j.encrypt.RequestDecryptor;
import com.asialjim.gateway4j.encrypt.ResponseEncryptor;
import com.asialjim.gateway4j.route.*;
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.CredentialForwardingInjector;
import com.asialjim.gateway4j.security.IdentityInjector;
import com.asialjim.gateway4j.webflux.filter.*;
import com.asialjim.gateway4j.webflux.handler.RouteDefinitionConverter;
import com.asialjim.gateway4j.webflux.handler.SnapshotRouteDefinitionRepository;
import com.asialjim.web4j.Web4jProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.cloud.gateway.route.RouteDefinitionRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;

import java.util.List;

/**
 * WebFlux 适配层的自动配置。
 *
 * <p>与 WebMVC 版的关键差异：<b>热更新是推模型</b>——快照变了要发
 * {@link RefreshRoutesEvent}，SCC 才会重建路由表。WebMVC 版是拉模型，什么都不用做。
 *
 * @author Asial Jim
 */
/**
 * WebFlux 适配层的自动配置。
 *
 * <h2>为什么必须 before GatewayAutoConfiguration</h2>
 *
 * <p>Spring Cloud Gateway 的 {@code GatewayAutoConfiguration} 在没有其它
 * {@code RouteDefinitionRepository} 时会注册一个 {@code InMemoryRouteDefinitionRepository}。
 *
 * <p>而 {@code @ConditionalOnMissingBean} 是<b>顺序敏感</b>的——如果 SCC 先执行，
 * 它的空仓库已经注册，本模块的 {@code SnapshotRouteDefinitionRepository} 就会被跳过，
 * 结果网关一条路由都没有（所有请求 404，而且启动日志看起来完全正常）。
 *
 * <p>用 {@code beforeName} 而不是 {@code before} 类字面量：避免编译期依赖
 * {@code GatewayAutoConfiguration}（它是 SCC 内部类，不同版本可能挪位置）。
 */
@Slf4j
@AutoConfiguration(beforeName = "org.springframework.cloud.gateway.config.GatewayAutoConfiguration")
@ConditionalOnClass(name = "org.springframework.cloud.gateway.route.RouteDefinitionRepository")
@EnableConfigurationProperties(GatewayWebFluxProperties.class)
public class GatewayWebFluxAutoConfiguration {

    /**
     * 路由加载器。
     *
     * <p><b>用 {@code ObjectProvider<RouteSource>} 而不是直接注入 {@code RouteSource}</b>：
     * <ul>
     *   <li>直接注入时，有多个 {@code RouteSource} Bean 会报 "expected single matching bean"，
     *       那个错误指向本方法参数，使用者要自己推断原因</li>
     *   <li>直接注入 {@code RouteSourceConflictChecker} 会引入 Bean 顺序依赖——
     *       checker 在 starter 里，而 starter 依赖本模块，谁先谁后不确定</li>
     * </ul>
     *
     * <p>用 {@code ObjectProvider} 延迟拿全部候选，再调 {@link RouteSourceConflictChecker#of}
     * 做显式检查——顺序无关，错误信息明确。
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public RouteLoader webfluxRouteLoader(ObjectProvider<RouteSource> routeSources,
                                          ApplicationEventPublisher publisher) {

        RouteSource routeSource = RouteSourceConflictChecker
                .of(routeSources.orderedStream().toList())
                .resolved();

        RouteLoader loader = new RouteLoader(
                routeSource,
                RouteValidator.standard(),
                com.asialjim.gateway4j.route.PollingPolicy.defaults());

        // 推模型：快照变了通知 SCC 重建路由表
        loader.addListener(snapshot -> refresh(publisher, snapshot));

        /*
         * 关键：这里不能调 loader.start()。
         *
         * start() 会同步加载路由并触发刷新事件，事件监听者（SCC 的 CachingRouteLocator）
         * 立刻去取路由定义 → 需要 RouteDefinitionRepository → 它依赖本方法正在创建的
         * RouteLoader → 循环依赖，启动失败。
         *
         * 所以只构造不启动，由 RouteLoaderLifecycle 在容器就绪后启动。
         */

        log.debug("[gateway]-webflux-装配-路由加载器已创建（延迟启动） source={}",
                routeSource.sourceId());

        return loader;
    }

    private static void refresh(ApplicationEventPublisher publisher, RouteSnapshot snapshot) {
        if (log.isDebugEnabled())
            log.debug("[gateway]-webflux-发布刷新事件 version={} count={}",
                    snapshot.version(), snapshot.size());
        publisher.publishEvent(new RefreshRoutesEvent(snapshot));
    }

    @Bean
    @ConditionalOnMissingBean
    public RouteDefinitionConverter routeDefinitionConverter() {
        return new RouteDefinitionConverter();
    }

    @Bean
    public RouteDefinitionRepository snapshotRouteDefinitionRepository(
            RouteLoader loader, RouteDefinitionConverter converter) {
        log.debug("[gateway]-webflux-装配-路由定义仓库已注册");
        return new SnapshotRouteDefinitionRepository(loader, converter);
    }

    /**
     * 容器就绪后再启动路由加载器。
     *
     * <p>{@link org.springframework.context.SmartLifecycle} 的 {@code start()} 在所有
     * 单例 Bean 创建完之后调用——那时 {@code routeLoader} 已经不在创建中，
     * 刷新事件引发的连锁依赖不会再撞上循环。
     */
    @Bean
    public SmartLifecycle routeLoaderLifecycle(RouteLoader loader) {
        return new SmartLifecycle() {
            private volatile boolean running = false;

            @Override
            public void start() {
                loader.start();
                this.running = true;
                log.debug("[gateway]-webflux-装配-路由加载器已启动 count={}", loader.current().size());
            }

            @Override
            public void stop() {
                loader.close();
                this.running = false;
            }

            @Override
            public boolean isRunning() {
                return this.running;
            }
        };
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
     * 认证过滤器工厂。
     *
     * <p><b>不用 {@code @Component}</b>：使用方的 {@code @SpringBootApplication} 只扫自己的包，
     * 扫不到库里的类。必须在自动配置里显式注册——否则运行时 SCC 会报
     * "Unable to find GatewayFilterFactory with name Gateway4jAuth"。
     */
    @Bean
    @ConditionalOnMissingBean
    public Gateway4jAuthFilterFactory gateway4jAuthFilterFactory(
            Authenticator authenticator, IdentityInjector identityInjector) {
        return new Gateway4jAuthFilterFactory(authenticator, identityInjector);
    }

    /**
     * traceId 注入 —— 全局，覆盖所有路由（含未匹配的 404）。
     *
     * <p>不用按路由编织的 {@code GatewayFilter}：那样没匹配到路由的请求就没有 traceId，
     * 而 404 恰恰是最需要追的。
     */
    @Bean
    @ConditionalOnMissingBean
    public TraceGlobalFilter gateway4jTraceGlobalFilter() {
        return new TraceGlobalFilter();
    }

    /**
     * 异常兜底 —— 让 WebFlux 栈的错误响应格式与 WebMVC 栈一致。
     *
     * <p>SCC 默认返回 {@code {"timestamp","path","status","error","message","requestId"}}，
     * 而 WebMVC 栈返回 {@code standard4j} 的 {@code Result}。同一个网关产品两个栈格式不同，
     * 使用方切换栈时前端得全改。
     */
    @Bean
    @ConditionalOnMissingBean
    public ErrorHandlingGlobalFilter gateway4jErrorHandlingGlobalFilter() {
        return new ErrorHandlingGlobalFilter();
    }

    /**
     * 错误响应兜底 —— 覆盖 {@code GlobalFilter} 到不了的 404。
     *
     * <p>没有这个 Bean 时，未匹配路由的响应是 SCC 的原始格式：
     * {@code {"timestamp","path","status","error","requestId"}}，
     * 与 WebMVC 栈的 {@code standard4j.Result} 不一致。
     */
    @Bean
    @ConditionalOnMissingBean(StandardErrorWebExceptionHandler.class)
    public StandardErrorWebExceptionHandler gateway4jErrorWebExceptionHandler() {
        return new StandardErrorWebExceptionHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    public Gateway4jAnnoFilterFactory gateway4jAnnoFilterFactory(
            ObjectProvider<Web4jProperties> web4jProperties) {
        /*
         * 身份头来自 web4j 的配置，与 WebMVC 栈同一份 —— 改一处两边都生效。
         *
         * ObjectProvider：使用方可能没引 web4j starter，那种情况下用默认值，
         * 不能让网关因此起不来。
         */
        Web4jProperties w4 = web4jProperties.getIfAvailable(Web4jProperties::new);
        return new Gateway4jAnnoFilterFactory(List.copyOf(w4.getIdentity().all()));
    }

    /**
     * 请求解密过滤器工厂。
     *
     * <p>加解密器是可选的——没配 {@code RequestDecryptor} Bean 时，
     * 开了 {@code requestDecrypt: true} 的路由会打 WARN 并原样透传。
     */
    @Bean
    @ConditionalOnMissingBean
    public Gateway4jDecryptFilterFactory gateway4jDecryptFilterFactory(
            ObjectProvider<RequestDecryptor> decryptors) {
        return new Gateway4jDecryptFilterFactory(decryptors.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    public Gateway4jEncryptFilterFactory gateway4jEncryptFilterFactory(
            ObjectProvider<ResponseEncryptor> encryptors) {
        return new Gateway4jEncryptFilterFactory(encryptors.orderedStream().toList());
    }
}
