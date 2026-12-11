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

import com.asialjim.gateway4j.encrypt.RequestDecryptor;
import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.IdentityInjector;
import com.asialjim.gateway4j.webmvc.support.TargetUriBuilder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * 按路由声明编织过滤器链。
 *
 * <h2>顺序（固定，不可配）</h2>
 *
 * <pre>
 *   globalException     最外层，任何异常都能兜住
 *     trace             traceId 要尽早可用，后续日志都带上
 *       anno/auth       认证在解密之前 —— 先确认身份，再处理内容
 *         decrypt       解密在认证之后 —— 未认证的请求不该消耗解密算力
 *           proxy       构造代理请求（含 stripParts 路径截断）→ 上游服务
 * </pre>
 *
 * <p><b>响应加密不在这条链上。</b> {@code HandlerFunction} 拿到的 {@code ServerResponse}
 * 没有 body getter——body 在 handler 执行完后才由框架写出，链上的过滤器改不了内容。
 * 真正的加密由 {@code RouteResponseEncryptFilter}（Servlet Filter +
 * {@code ContentCachingResponseWrapper}）完成，见那个类的注释。
 *
 * <p><b>auth 必须在 decrypt 之前。</b> 反过来的后果：任何人发个畸形加密包过来，
 * 网关先花 CPU 解密，再发现没认证——这是不需要任何凭证的 DoS 面。
 *
 * <h2>为什么顺序不可配</h2>
 *
 * <p>让配置能调顺序，一定会有人在某个紧急需求下改反，然后忘记改回来。
 * 而这种错误不会立刻暴露，只会在被利用时才显现。
 *
 * @author Asial Jim
 */
@Slf4j
public final class RouteFilterChain {

    private final Authenticator authenticator;
    private final IdentityInjector identityInjector;
    private final List<String> identityHeaders;
    private final List<RequestDecryptor> decryptors;

    public RouteFilterChain(Authenticator authenticator,
                            IdentityInjector identityInjector,
                            List<String> identityHeaders,
                            List<RequestDecryptor> decryptors) {
        this.authenticator = Objects.requireNonNull(authenticator, "authenticator 不能为空");
        this.identityInjector = Objects.requireNonNull(identityInjector, "identityInjector 不能为空");
        this.identityHeaders = List.copyOf(identityHeaders);
        this.decryptors = List.copyOf(decryptors);
    }

    /**
     * 为一条路由构造 handler。
     *
     * @param spec  路由声明
     * @param proxy 转发执行器
     * @return 带完整过滤器链的 handler
     */
    public HandlerFunction<ServerResponse> weave(RouteSpec spec, ProxyExchange proxy) {

        // 最内层：转发到上游
        HandlerFunction<ServerResponse> handler = request -> {
            URI target = TargetUriBuilder.build(spec, request.path(), request.uri().getQuery());

            if (log.isDebugEnabled())
                log.debug("[gateway]-转发-{} {} → {}", request.method(), request.path(), target);

            ProxyExchange.Request proxyRequest = proxy.request(request)
                    .method(request.method())
                    .uri(target)
                    /*
                     * 捕获上游响应的 Content-Type。
                     *
                     * ProxyExchange 写响应时不透传上游头到 HttpServletResponse，
                     * 所以响应加密过滤器只能从这里拿类型。
                     *
                     * 捕获时机在 exchange() 内部、写响应之前——正好够。
                     */
                    .responseConsumer((response, serverResponse) -> {
                        var headers = response.getHeaders();
                        if (headers.getContentType() != null)
                            request.servletRequest().setAttribute(
                                    RouteResponseEncryptFilter.CONTENT_TYPE_ATTRIBUTE,
                                    headers.getContentType().toString());
                    })
                    .build();

            return proxy.exchange(proxyRequest);
        };

        // 后加的在外层，所以倒序套。
        //
        // HandlerFunction 本身没有 filter() 方法（那是 RouterFunction 的），
        // 所以手动包一层 lambda：新 handler = 调用过滤器，过滤器的 next 是内层 handler。
        if (spec.requestDecrypt() && !this.decryptors.isEmpty())
            handler = wrap(new RequestDecryptFilter(this.decryptors), handler);

        if (spec.auth())
            /*
             * 凭证来源跟着路由走 —— spec.credential() 决定从 Cookie / 头 / Bearer 读。
             * 读出来之后注入到哪，由 IdentityInjector 按 web4j.identity.* 统一决定。
             */
            handler = wrap(new AuthFilter(this.authenticator, this.identityInjector,
                    spec.credential()), handler);
        else
            handler = wrap(new AnnoFilter(this.identityHeaders), handler);

        handler = wrap(new TraceFilter(), handler);
        handler = wrap(new GlobalExceptionFilter(), handler);

        return handler;
    }

    /**
     * 用一个 {@link HandlerFilterFunction} 包住内层 handler。
     *
     * <p>外层拿到的请求会先经过过滤器处理，再交给内层；内层返回的响应再由外层加工。
     */
    private static HandlerFunction<ServerResponse> wrap(
            HandlerFilterFunction<ServerResponse, ServerResponse> filter,
            HandlerFunction<ServerResponse> next) {
        return request -> filter.filter(request, next);
    }
}
