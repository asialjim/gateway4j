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
package com.asialjim.gateway4j.webflux.handler;

import com.asialjim.gateway4j.route.RouteLoader;
import com.asialjim.gateway4j.route.RouteSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.cloud.gateway.route.RouteDefinitionRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 从 {@link RouteLoader} 的当前快照提供路由定义。
 *
 * <h2>调用时机</h2>
 *
 * <p>Spring Cloud Gateway <b>只在重建路由表时</b>调 {@link #getRouteDefinitions()}——
 * 不是每次请求。所以这里直接读 {@code loader.current()} 即可，不需要额外缓存。
 *
 * <p>热更新的链路：
 * <pre>
 *   快照变了
 *     → RouteChangeListener 发布 RefreshRoutesEvent
 *     → SCC 的 CachingRouteLocator 清缓存
 *     → 重新调 getRouteDefinitions()
 *     → 拿到新快照转成的 RouteDefinition
 * </pre>
 *
 * <h2>为什么 save / delete 是空实现</h2>
 *
 * <p>这两个方法给 Actuator 的 {@code /actuator/gateway/routes} 端点用——
 * 路由的增删由 {@code RouteSource} 侧负责（改 Nacos 配置、改数据库表），
 * 不走 SCC 的 API。
 *
 * <p>留空实现而不是抛异常：Actuator 某些操作会调到它们，抛异常会让端点报 500，
 * 看起来像网关坏了。
 *
 * @author Asial Jim
 */
@Slf4j
public class SnapshotRouteDefinitionRepository implements RouteDefinitionRepository {

    private final RouteLoader loader;
    private final RouteDefinitionConverter converter;

    public SnapshotRouteDefinitionRepository(RouteLoader loader, RouteDefinitionConverter converter) {
        this.loader = loader;
        this.converter = converter;
    }

    @Override
    public Flux<RouteDefinition> getRouteDefinitions() {
        RouteSnapshot snapshot = this.loader.current();

        if (log.isDebugEnabled())
            log.debug("[gateway]-webflux-提供路由定义 version={} count={}",
                    snapshot.version(), snapshot.size());

        return Flux.fromIterable(this.converter.convert(snapshot));
    }

    @Override
    public Mono<Void> save(Mono<RouteDefinition> route) {
        return route.doOnNext(r ->
                log.debug("[gateway]-webflux-save 被调用 name={}（路由增删由 RouteSource 负责，忽略）",
                        r.getId())).then();
    }

    @Override
    public Mono<Void> delete(Mono<String> routeId) {
        return routeId.doOnNext(id ->
                log.debug("[gateway]-webflux-delete 被调用 id={}（路由增删由 RouteSource 负责，忽略）", id))
                .then();
    }
}
