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
import com.asialjim.gateway4j.encrypt.RequestDecryptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;
import java.util.Optional;

/**
 * 请求体解密。
 *
 * <h2>没有解密器时原样透传</h2>
 *
 * <p>路由开了 {@code requestDecrypt: true} 但容器里没有 {@link RequestDecryptor} Bean：
 * 不打 500、不报错，只是不加这一层。降级后业务侧会看到"我期望明文，收到密文"，
 * 错误信息直指问题——比网关 500 好排查。
 *
 * <p>同理，如果所有解密器都不 {@code supports()} 这个 Content-Type，也原样透传。
 *
 * @author Asial Jim
 */
@Slf4j
public final class RequestDecryptFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    private final List<RequestDecryptor> decryptors;

    public RequestDecryptFilter(List<RequestDecryptor> decryptors) {
        this.decryptors = List.copyOf(decryptors);
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {

        MediaTypeInfo contentType = MediaTypeInfo.parse(
                request.headers().firstHeader("Content-Type"));

        if (contentType == null) {
            if (log.isDebugEnabled())
                log.debug("[gateway]-解密-跳过 无 Content-Type path={}", request.path());
            return next.handle(request);
        }

        Optional<RequestDecryptor> decryptor = this.decryptors.stream()
                .filter(d -> d.supports(contentType))
                .findFirst();

        if (decryptor.isEmpty()) {
            log.warn("[gateway]-解密-无匹配解密器，原样透传 contentType={} path={}",
                    contentType.value(), request.path());
            return next.handle(request);
        }

        byte[] body = request.body(byte[].class);
        if (body == null || body.length == 0)
            return next.handle(request);

        byte[] plain = decryptor.get().decrypt(body);

        if (log.isDebugEnabled())
            log.debug("[gateway]-解密-成功 contentType={} {}B → {}B path={}",
                    contentType.value(), body.length, plain.length, request.path());

        // 重建请求：换成解密后的 body。
        // ServerRequest.from(...).body(byte[]) 会把 content-type 保留，
        // 只是 body 字节换了——下游拿到的就是明文。
        ServerRequest mutated = ServerRequest.from(request)
                .body(plain)
                .build();

        return next.handle(mutated);
    }
}
