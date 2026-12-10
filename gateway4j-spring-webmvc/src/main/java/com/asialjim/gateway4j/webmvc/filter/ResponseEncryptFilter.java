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

import com.asialjim.gateway4j.encrypt.ResponseEncryptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;

/**
 * 响应体加密 —— <b>占位，实际加密在 {@code ResponseBodyAdvice} 里做</b>。
 *
 * <h2>为什么过滤器做不了</h2>
 *
 * <p>Spring 7 的 {@code ServerResponse} 没有 body getter，body 在
 * {@code HandlerFunction} 执行完后才由框架序列化写出。{@code HandlerFilterFunction}
 * 拿到的是"还没写的响应描述"，改不了它的内容。
 *
 * <p>所以真正的加密在 {@code RouteAwareEncryptAdvice}（{@code ResponseBodyAdvice}）
 * 里：它在 {@code HttpMessageConverter} 写出前介入，能拿到 body 对象并返回替换值。
 *
 * <p>这个类保留在链上，作用只是：
 * <ul>
 *   <li>在日志里表达"这条路由要走加密"</li>
 *   <li>把 {@code ResponseEncryptor} 的选择结果提前算好（advice 会再算一次，但那是
 *       {@code supports()} 的廉价判断）</li>
 * </ul>
 *
 * @author Asial Jim
 */
@Slf4j
public final class ResponseEncryptFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    private final List<ResponseEncryptor> encryptors;

    public ResponseEncryptFilter(List<ResponseEncryptor> encryptors) {
        this.encryptors = List.copyOf(encryptors);
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {

        if (log.isDebugEnabled())
            log.debug("[gateway]-加密-标记路由需要加密 path={} encryptors={}",
                    request.path(), this.encryptors.size());

        // 真正的加密由 RouteAwareEncryptAdvice 完成
        return next.handle(request);
    }
}
