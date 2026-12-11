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
package com.asialjim.gateway4j.webflux.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;

import java.util.List;

/**
 * 匿名路由的身份头清理 —— 对应 {@code RouteDefinitionConverter.ANNO_FILTER}。
 *
 * <p>"这条路由不需要认证，那我什么都不用做"是错的。不抹掉客户端传来的身份头，
 * 下游某个公开接口顺手读了 {@code x-user-id}（比如做统计），客户端就能通过公开路由
 * 伪造身份。
 *
 * <p><b>下游看到身份头，就一定是网关写的。</b>
 *
 * <p>要抹的头由 {@code gateway.identity.headers} 配置——与 WebMVC 版共用同一份配置，
 * 改一处两边都生效。
 *
 * @author Asial Jim
 */
@Slf4j
public class Gateway4jAnnoFilterFactory
        extends AbstractGatewayFilterFactory<Gateway4jAnnoFilterFactory.Config> {

    public static final String NAME = "Gateway4jAnno";

    private final List<String> identityHeaders;

    public Gateway4jAnnoFilterFactory(List<String> identityHeaders) {
        super(Config.class);
        this.identityHeaders = List.copyOf(identityHeaders);
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {
            if (this.identityHeaders.isEmpty())
                return chain.filter(exchange);

            if (log.isDebugEnabled())
                log.debug("[gateway]-webflux-匿名路由-抹身份头 path={} headers={}",
                        exchange.getRequest().getPath(), this.identityHeaders);

            return chain.filter(exchange.mutate()
                    .request(request -> request.headers(h -> this.identityHeaders.forEach(h::remove)))
                    .build());
        };
    }

    @Override
    public String name() {
        return NAME;
    }

    public static class Config {
    }
}
