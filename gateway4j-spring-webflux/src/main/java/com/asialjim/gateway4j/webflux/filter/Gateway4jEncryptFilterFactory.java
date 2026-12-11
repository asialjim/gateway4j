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
import com.asialjim.gateway4j.encrypt.ResponseEncryptor;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.OrderedGatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Optional;

/**
 * 响应体加密 —— 对应 {@code RouteDefinitionConverter.ENCRYPT_FILTER}。
 *
 * <h2>响应式栈下的 body 改写</h2>
 *
 * <p>WebFlux 的响应体是写出时才知道的。所以这里用 {@link ServerHttpResponseDecorator}
 * 拦截 {@code writeWith}：
 * <pre>
 *   ① 上游返回 Flux&lt;DataBuffer&gt;
 *   ② 拼成一整块
 *   ③ 加密（切 boundedElastic）
 *   ④ 写回新的 DataBuffer
 * </pre>
 *
 * <p><b>代价</b>：响应体不再流式——必须全部读进内存才能加密。对于大文件下载这类场景
 * 应该关掉 {@code responseEncrypt}，或者让加密器支持分段。
 *
 * <h2>没有加密器时原样透传</h2>
 *
 * <p>与 WebMVC 版一致：只打 WARN，不报错。
 *
 * @author Asial Jim
 */
@Slf4j
public class Gateway4jEncryptFilterFactory
        extends AbstractGatewayFilterFactory<Gateway4jEncryptFilterFactory.Config> {

    public static final String NAME = "Gateway4jEncrypt";

    private final List<ResponseEncryptor> encryptors;

    public Gateway4jEncryptFilterFactory(List<ResponseEncryptor> encryptors) {
        super(Config.class);
        this.encryptors = List.copyOf(encryptors);
    }

    /**
     * 加密过滤器必须在 {@code NettyWriteResponseFilter} <b>之前</b>（order 更小）。
     *
     * <p>{@code NettyWriteResponseFilter} 的 order 是 {@code -1}，它负责把上游响应
     * 写回客户端。如果加密 filter 的 order 是默认的 {@code 0}，它就排在内层——
     * 那时 {@code NettyWriteResponseFilter} 已经拿着原始 response 了，
     * decorator 根本不会被调用（实测 {@code writeWith} 一次都没进）。
     *
     * <p>所以固定 {@code -2}：先包 response，再让 Netty 往里写。
     */
    private static final int ORDER = -2;

    @Override
    public GatewayFilter apply(Config config) {
        return new OrderedGatewayFilter((exchange, chain) -> {

            ServerHttpResponse original = exchange.getResponse();

            ServerHttpResponse decorated = new ServerHttpResponseDecorator(original) {
                @Override
                public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
                    if (log.isDebugEnabled())
                        log.debug("[gateway]-webflux-加密-进入 writeWith path={}",
                                exchange.getRequest().getPath());

                    MediaTypeInfo contentType = MediaTypeInfo.parse(
                            getHeaders().getContentType() == null
                                    ? null
                                    : getHeaders().getContentType().toString());

                    if (contentType == null) {
                        if (log.isDebugEnabled())
                            log.debug("[gateway]-webflux-加密-跳过 无 Content-Type path={}",
                                    exchange.getRequest().getPath());
                        return super.writeWith(body);
                    }

                    Optional<ResponseEncryptor> encryptor = encryptors.stream()
                            .filter(e -> e.supports(contentType))
                            .findFirst();

                    if (encryptor.isEmpty()) {
                        log.warn("[gateway]-webflux-加密-无匹配加密器，原样返回 contentType={} path={}",
                                contentType.value(), exchange.getRequest().getPath());
                        return super.writeWith(body);
                    }

                    // 拼成整块 → 加密 → 写回
                    Flux<? extends DataBuffer> flux = Flux.from(body);
                    return DataBufferUtils.join(flux)
                            .flatMap(dataBuffer -> {
                                byte[] plain = new byte[dataBuffer.readableByteCount()];
                                dataBuffer.read(plain);
                                DataBufferUtils.release(dataBuffer);

                                // 加密是 CPU 运算，切线程
                                return Mono.fromCallable(() -> encryptor.get().encrypt(plain))
                                        .subscribeOn(Schedulers.boundedElastic())
                                        .flatMap(cipher -> {
                                            if (log.isDebugEnabled())
                                                log.debug("[gateway]-webflux-加密-成功 {}B → {}B path={}",
                                                        plain.length, cipher.length,
                                                        exchange.getRequest().getPath());

                                            DataBufferFactory factory = getDelegate().bufferFactory();
                                            getHeaders().setContentLength(cipher.length);
                                            return super.writeWith(Mono.just(factory.wrap(cipher)));
                                        });
                            })
                            .onErrorResume(e -> {
                                log.warn("[gateway]-webflux-加密失败 path={}",
                                        exchange.getRequest().getPath(), e);
                                return Mono.error(e);
                            });
                }
                /**
                 * {@code NettyWriteResponseFilter} 根据上游是否有 flush 决定走哪个方法。
                 * 两条路径都要拦——只覆盖 {@code writeWith} 会漏掉流式响应。
                 */
                @Override
                public Mono<Void> writeAndFlushWith(Publisher<? extends Publisher<? extends DataBuffer>> body) {
                    if (log.isDebugEnabled())
                        log.debug("[gateway]-webflux-加密-进入 writeAndFlushWith path={}",
                                exchange.getRequest().getPath());

                    // 把双层 Publisher 摊平再走统一逻辑
                    return writeWith(Flux.from(body).flatMap(Flux::from));
                }
            };

            return chain.filter(exchange.mutate().response(decorated).build());
        }, ORDER);
    }

    @Override
    public String name() {
        return NAME;
    }

    public static class Config {
    }
}
