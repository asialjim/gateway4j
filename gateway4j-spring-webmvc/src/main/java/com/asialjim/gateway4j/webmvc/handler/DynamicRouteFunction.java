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
package com.asialjim.gateway4j.webmvc.handler;

import com.asialjim.gateway4j.route.CompiledRoute;
import com.asialjim.gateway4j.route.RouteLoader;
import com.asialjim.gateway4j.route.RouteSnapshot;
import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.webmvc.filter.RouteFilterChain;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.Objects;
import java.util.Optional;

/**
 * 动态路由 —— 每次请求都读最新快照，天然热更新。
 *
 * <h2>为什么不用 RouterFunctions.Builder</h2>
 *
 * <p>{@code GatewayRouterFunctions.route().GET(path, handler).build()} 出来的是
 * <b>不可变</b>的 {@code RouterFunction}，而 Spring MVC 的 {@code RouterFunctionMapping}
 * 在 {@code afterPropertiesSet()} 时把它拍平成映射表——<b>运行期换 Bean 不生效</b>，
 * 热更新做不到。
 *
 * <p>所以实现一个"每次 route() 都读快照"的 {@link RouterFunction}：路由匹配时就地决策，
 * 快照一换，下次请求自然用新的。
 *
 * <h2>匹配成本</h2>
 *
 * <p>每次请求线性遍历所有路由做 pattern 匹配。{@link com.asialjim.gateway4j.route.RoutePattern}
 * 是预编译的正则（{@link RouteLoader} 加载时编译，缓存在 {@link CompiledRoute} 里），
 * 几千条路由的全量遍历在微秒级——对比一次 Redis 查询（几百微秒）可以忽略。
 *
 * <h2>线程安全</h2>
 *
 * <p>无状态：只持有 {@code RouteLoader} 和 {@code ProxyExchange} 的引用，
 * 每次 {@code route()} 从 {@code loader.current()} 取快照。{@code current()}
 * 是 {@code AtomicReference.get()}，无锁。
 *
 * @author Asial Jim
 */
@Slf4j
public final class DynamicRouteFunction implements RouterFunction<ServerResponse> {

    private final RouteLoader loader;
    private final RouteFilterChain filterChain;
    private final ProxyExchange proxyExchange;

    public DynamicRouteFunction(RouteLoader loader,
                                RouteFilterChain filterChain,
                                ProxyExchange proxyExchange) {
        this.loader = Objects.requireNonNull(loader, "loader 不能为空");
        this.filterChain = Objects.requireNonNull(filterChain, "filterChain 不能为空");
        this.proxyExchange = Objects.requireNonNull(proxyExchange, "proxyExchange 不能为空");
    }

    @Override
    public Optional<HandlerFunction<ServerResponse>> route(ServerRequest request) {
        RouteSnapshot snapshot = this.loader.current();
        String path = request.path();

        Optional<CompiledRoute> matched = snapshot.match(path);

        if (matched.isEmpty()) {
            if (log.isDebugEnabled())
                log.debug("[gateway]-路由-未匹配 path={} version={}", path, snapshot.version());
            // 交给下一个 HandlerMapping（默认 404）
            return Optional.empty();
        }

        CompiledRoute route = matched.get();

        if (log.isDebugEnabled())
            log.debug("[gateway]-路由-命中 name={} path={} service={} version={}",
                    route.name(), path, route.spec().resolvedService(), snapshot.version());

        HandlerFunction<ServerResponse> handler = this.filterChain.weave(route.spec(), this.proxyExchange);

        // 把命中的路由塞进 request attribute —— ResponseBodyAdvice 靠它判断
        // 这条路由要不要加密响应（advice 看不到 RouteSpec，只知道有个请求）
        if (route.spec().responseEncrypt()) {
            handler = wrapForAttribute(handler, route.spec());
        }

        return Optional.of(handler);
    }

    /**
     * 包一层：在调用真正的 handler 之前，把 {@link RouteSpec} 写进 request attribute。
     *
     * <p>只有开了 {@code responseEncrypt} 的路由才包——绝大多数路由不需要这点开销。
     */
    private static HandlerFunction<ServerResponse> wrapForAttribute(
            HandlerFunction<ServerResponse> next, com.asialjim.gateway4j.route.RouteSpec spec) {
        return request -> {
            request.servletRequest()
                   .setAttribute(com.asialjim.gateway4j.webmvc.support.MatchedRouteHolder.ATTRIBUTE, spec);
            return next.handle(request);
        };
    }

    /**
     * 供 {@code RouteChangeListener} 调用 —— WebMVC 栈下其实什么都不用做。
     *
     * <p>因为 {@link #route} 每次读最新快照，快照一换就自动生效。留这个方法是为了
     * 让调用方能表达"路由变了"这个语义（打日志、埋点），而不是为了触发重建。
     *
     * @param snapshot 新快照
     */
    public void onRouteChanged(RouteSnapshot snapshot) {
        log.debug("[gateway]-路由-快照已更新 version={} count={} source={}（WebMVC 无需重建）",
                snapshot.version(), snapshot.size(), snapshot.sourceId());
    }
}
