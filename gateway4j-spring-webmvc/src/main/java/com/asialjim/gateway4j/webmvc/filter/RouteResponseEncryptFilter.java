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

import com.asialjim.gateway4j.encrypt.MediaTypeInfo;
import com.asialjim.gateway4j.encrypt.ResponseEncryptor;
import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.webmvc.support.MatchedRouteHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * 响应体加密 —— 按路由决定，用 Servlet Filter 实现。
 *
 * <h2>为什么不是 ResponseBodyAdvice</h2>
 *
 * <p>试过了，不生效。{@code ProxyExchange.exchange(...)} 返回的 {@code ServerResponse}
 * 直接写响应，<b>不经过 {@code HttpMessageConverter}</b>——而
 * {@code ResponseBodyAdvice} 只在消息转换器链上被调。所以 advice 的
 * {@code beforeBodyWrite} 一次都不会执行。
 *
 * <h2>为什么不是 HandlerFilterFunction</h2>
 *
 * <p>Spring 7 的 {@code ServerResponse} 没有 body getter，body 在
 * {@code HandlerFunction} 执行完后才写出——过滤器拿不到内容。
 *
 * <h2>Filter 方案怎么工作</h2>
 *
 * <pre>
 *   Servlet Filter 进来
 *     → 包一层 ContentCachingResponseWrapper（把写出的内容缓存在内存）
 *     → chain.doFilter（DispatcherServlet → DynamicRouteFunction → 转发上游）
 *     → 回来后：
 *         读 request attribute 拿到 RouteSpec
 *         要加密 → 读缓存的 body → 加密 → 直接写原始 response
 *         不加密 → copyBodyToResponse 原样吐出
 * </pre>
 *
 * <p><b>代价</b>：响应体会被完整缓存在内存里。大文件下载这类场景应该关掉
 * {@code responseEncrypt}——加密本来也需要完整 body。
 *
 * @author Asial Jim
 */
@Slf4j
public class RouteResponseEncryptFilter extends OncePerRequestFilter {

    /**
     * 上游响应的 Content-Type 存放位置。
     *
     * <p>{@code ProxyExchange} 写响应时<b>不会</b>把上游的 Content-Type 复制到
     * {@code HttpServletResponse}——实测 body 进去了但 {@code getHeaderNames()} 是空的。
     *
     * <p>所以转发时用 {@code responseConsumer} 先把上游头捕获到这里，
     * 本过滤器再读。
     */
    public static final String CONTENT_TYPE_ATTRIBUTE =
            "com.asialjim.gateway4j.upstreamContentType";

    private final List<ResponseEncryptor> encryptors;

    public RouteResponseEncryptFilter(List<ResponseEncryptor> encryptors) {
        this.encryptors = List.copyOf(encryptors);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {

        // 没有加密器时不做任何事——连包装都省了
        if (this.encryptors.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }

        ContentCachingResponseWrapper cached = new ContentCachingResponseWrapper(response);

        try {
            chain.doFilter(request, cached);
        } finally {
            // 无论成功失败都要处理，否则响应体丢失
            writeBack(request, cached);
        }
    }

    private void writeBack(HttpServletRequest request, ContentCachingResponseWrapper cached)
            throws IOException {

        RouteSpec spec = MatchedRouteHolder.get(request);

        // 这条路由没开加密（或者根本没匹配到路由）
        if (spec == null || !spec.responseEncrypt()) {
            cached.copyBodyToResponse();
            return;
        }

        byte[] plain = cached.getContentAsByteArray();

        if (plain.length == 0) {
            cached.copyBodyToResponse();
            return;
        }

        /*
         * Content-Type 有两处来源，按可靠性排序：
         *
         * ① request attribute —— 转发时用 ProxyExchange.responseConsumer 捕获的上游头。
         *    这是唯一准确的值：它来自上游真实响应。
         *
         * ② ContentCachingResponseWrapper.getContentType() —— ProxyExchange 写响应时
         *    不透传上游头，实测这里是 null，只能作为兜底。
         */
        Object captured = request.getAttribute(CONTENT_TYPE_ATTRIBUTE);
        String rawContentType = captured != null ? captured.toString() : cached.getContentType();

        MediaTypeInfo contentType = MediaTypeInfo.parse(rawContentType);

        if (contentType == null) {
            log.warn("[gateway]-加密-跳过 拿不到 Content-Type path={} bodyLen={}",
                    request.getRequestURI(), plain.length);
            cached.copyBodyToResponse();
            return;
        }

        Optional<ResponseEncryptor> encryptor = this.encryptors.stream()
                .filter(e -> e.supports(contentType))
                .findFirst();

        if (encryptor.isEmpty()) {
            log.warn("[gateway]-加密-无匹配加密器，原样返回 contentType={} path={}",
                    contentType.value(), request.getRequestURI());
            cached.copyBodyToResponse();
            return;
        }

        byte[] cipher = encryptor.get().encrypt(plain);

        // 直接写原始 response —— 不走 cached（它的 buffer 里还是明文）
        HttpServletResponse raw = (HttpServletResponse) cached.getResponse();
        raw.setContentLength(cipher.length);
        raw.getOutputStream().write(cipher);

        if (log.isDebugEnabled())
            log.debug("[gateway]-加密-成功 {}B → {}B path={}",
                    plain.length, cipher.length, request.getRequestURI());
    }
}
