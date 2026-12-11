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

import com.asialjim.gateway4j.encrypt.MediaTypeInfo;
import com.asialjim.gateway4j.encrypt.RequestDecryptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Optional;

/**
 * 请求体解密 —— 对应 {@code RouteDefinitionConverter.DECRYPT_FILTER}。
 *
 * <h2>响应式栈下的 body 处理</h2>
 *
 * <p>WebFlux 的请求体是 {@code Flux<DataBuffer>}——只能读一次。所以流程是：
 * <pre>
 *   ① DataBufferUtils.join 把流拼成一整块
 *   ② 解密（切 boundedElastic，因为解密是 CPU 密集）
 *   ③ 用 ServerHttpRequestDecorator 换掉 body
 * </pre>
 *
 * <p><b>不这么做会怎样</b>：直接对 originalRequest 读 body 会在下游再读时得到空流——
 * 因为流已经被消费了。
 *
 * <h2>没有解密器时原样透传</h2>
 *
 * <p>与 WebMVC 版一致：不报错、不 500，只打 WARN。降级后业务侧会看到
 * "我期望明文，收到密文"，比网关 500 好排查。
 *
 * @author Asial Jim
 */
@Slf4j
public class Gateway4jDecryptFilterFactory
        extends AbstractGatewayFilterFactory<Gateway4jDecryptFilterFactory.Config> {

    public static final String NAME = "Gateway4jDecrypt";

    private final List<RequestDecryptor> decryptors;

    public Gateway4jDecryptFilterFactory(List<RequestDecryptor> decryptors) {
        super(Config.class);
        this.decryptors = List.copyOf(decryptors);
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {

            ServerHttpRequest request = exchange.getRequest();
            MediaTypeInfo contentType = MediaTypeInfo.parse(
                    request.getHeaders().getFirst("Content-Type"));

            if (contentType == null)
                return chain.filter(exchange);

            Optional<RequestDecryptor> decryptor = this.decryptors.stream()
                    .filter(d -> d.supports(contentType))
                    .findFirst();

            if (decryptor.isEmpty()) {
                log.warn("[gateway]-webflux-解密-无匹配解密器，原样透传 contentType={} path={}",
                        contentType.value(), request.getPath());
                return chain.filter(exchange);
            }

            return DataBufferUtils.join(request.getBody())
                    .flatMap(dataBuffer -> {
                        byte[] body = new byte[dataBuffer.readableByteCount()];
                        dataBuffer.read(body);
                        DataBufferUtils.release(dataBuffer);

                        if (body.length == 0)
                            return chain.filter(exchange);

                        // 解密是 CPU 运算，切到 boundedElastic 避免占 event loop
                        return Mono.fromCallable(() -> decryptor.get().decrypt(body))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(plain -> {
                                    if (log.isDebugEnabled())
                                        log.debug("[gateway]-webflux-解密-成功 {}B → {}B path={}",
                                                body.length, plain.length, request.getPath());

                                    return chain.filter(exchange.mutate()
                                            .request(decorate(request, plain))
                                            .build());
                                });
                    })
                    .onErrorResume(e -> {
                        log.warn("[gateway]-webflux-解密失败 path={}", request.getPath(), e);
                        return Mono.error(e);
                    });
        };
    }

    /** 用解密后的字节替换请求体 */
    private static ServerHttpRequest decorate(ServerHttpRequest request, byte[] body) {
        return new ServerHttpRequestDecorator(request) {

            @Override
            public Flux<DataBuffer> getBody() {
                DataBufferFactory factory = new DefaultDataBufferFactory();
                return Flux.defer(() -> Flux.just(factory.wrap(body)));
            }

            @Override
            public HttpHeaders getHeaders() {
                // Spring 7 移除了 writableHttpHeaders，只能自己复制一份可变的
                HttpHeaders headers = new HttpHeaders();
                headers.putAll(request.getHeaders());
                headers.setContentLength(body.length);
                return headers;
            }
        };
    }

    @Override
    public String name() {
        return NAME;
    }

    public static class Config {
    }
}
