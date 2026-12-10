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
package com.asialjim.gateway4j.webmvc.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;

/**
 * 匿名路由的身份头清理。
 *
 * <h2>为什么匿名路由也要处理</h2>
 *
 * <p>"这条路由不需要认证，那我什么都不用做"是错的。不抹掉客户端传来的身份头，
 * 下游某个公开接口顺手读了 {@code x-user-id}（比如做统计），客户端就能通过公开路由
 * 伪造身份。
 *
 * <p><b>下游看到身份头，就一定是网关写的。</b> 这是微服务架构的基本前提——
 * 做不到的话，每个服务都要自己验一遍令牌，网关就白做了。
 *
 * @author Asial Jim
 */
@Slf4j
public final class AnnoFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    private final List<String> identityHeaders;

    public AnnoFilter(List<String> identityHeaders) {
        this.identityHeaders = List.copyOf(identityHeaders);
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {

        if (this.identityHeaders.isEmpty())
            return next.handle(request);

        // 只删不写
        ServerRequest stripped = ServerRequest.from(request)
                .headers(h -> this.identityHeaders.forEach(h::remove))
                .build();

        if (log.isDebugEnabled())
            log.debug("[gateway]-匿名路由-已抹身份头 path={} headers={}",
                    request.path(), this.identityHeaders);

        return next.handle(stripped);
    }
}
