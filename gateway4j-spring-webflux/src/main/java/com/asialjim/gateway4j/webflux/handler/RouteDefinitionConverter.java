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

import com.asialjim.gateway4j.route.CredentialSource;
import com.asialjim.gateway4j.route.RouteSnapshot;
import com.asialjim.gateway4j.route.RouteSpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.handler.predicate.PredicateDefinition;
import org.springframework.cloud.gateway.route.RouteDefinition;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code RouteSpec} → {@code RouteDefinition}，并按声明编织 {@code FilterDefinition}。
 *
 * <h2>为什么是 FilterDefinition 而不是 GatewayFilter</h2>
 *
 * <p>Spring Cloud Gateway 的路由定义里存的是 {@code FilterDefinition}——只有名字和参数，
 * 真正的 {@code GatewayFilter} 由 {@code GatewayFilterFactory} 在重建路由表时按名字创建。
 *
 * <p>所以这里写名字，对应的 factory 由 {@code gateway4j-spring-webflux} 提供
 * （{@code AuthFilterFactory} / {@code AnnoFilterFactory}），{@code StripPrefix}
 * 用官方自带的。
 *
 * <h2>与 WebMVC 版的语义对应</h2>
 *
 * <table border="1">
 *   <tr><th>项</th><th>WebMVC</th><th>WebFlux</th></tr>
 *   <tr><td>路由载体</td><td>{@code RouterFunction}</td><td>{@code RouteDefinition}</td></tr>
 *   <tr><td>过滤器</td><td>{@code HandlerFilterFunction} 直接包装</td><td>{@code FilterDefinition} + Factory</td></tr>
 *   <tr><td>路径截断</td><td>构造代理请求时改 URI</td><td>官方 {@code StripPrefix} factory</td></tr>
 *   <tr><td>顺序</td><td>手工嵌套（倒序套）</td><td>按 {@code FilterDefinition} 列表顺序</td></tr>
 * </table>
 *
 * @author Asial Jim
 */
@Slf4j
public class RouteDefinitionConverter {

    /** 自定义 factory 的名字 —— 与对应 Factory 类的 NAME 常量一致 */
    public static final String AUTH_FILTER = "Gateway4jAuth";
    public static final String ANNO_FILTER = "Gateway4jAnno";
    public static final String DECRYPT_FILTER = "Gateway4jDecrypt";
    public static final String ENCRYPT_FILTER = "Gateway4jEncrypt";

    /** 官方自带的路径截断 factory */
    public static final String STRIP_PREFIX = "StripPrefix";

    /**
     * 把整个快照转成路由定义列表。
     *
     * @param snapshot 当前快照
     * @return 路由定义，顺序与快照里的 {@code routes} 一致
     */
    public List<RouteDefinition> convert(RouteSnapshot snapshot) {
        List<RouteDefinition> definitions = new ArrayList<>(snapshot.size());

        for (RouteSpec spec : snapshot.routes())
            definitions.add(convert(spec));

        return definitions;
    }

    private RouteDefinition convert(RouteSpec spec) {
        RouteDefinition definition = new RouteDefinition();
        definition.setId(spec.name());
        definition.setUri(URI.create(spec.resolvedService()));
        definition.setOrder(spec.order());

        // Path 断言
        PredicateDefinition predicate = new PredicateDefinition();
        predicate.setName("Path");
        predicate.addArg("pattern", spec.path());
        definition.setPredicates(List.of(predicate));

        // 过滤器编织
        List<FilterDefinition> filters = new ArrayList<>();

        /*
         * 顺序与 WebMVC 版一致（固定，不可配）：
         *
         *   anno/auth    先确认身份
         *     decrypt    再处理内容 —— 未认证的请求不该消耗解密算力
         *       strip    路径改写
         *       encrypt  响应侧
         */

        // 认证 / 匿名
        FilterDefinition auth = new FilterDefinition();
        auth.setName(spec.auth() ? AUTH_FILTER : ANNO_FILTER);

        /*
         * 凭证来源随路由走 —— 与 WebMVC 栈一致。
         *
         * FilterDefinition 只能传字符串，所以三个字段拆开传；
         * factory 那边用 Config.toSource() 拼回 CredentialSource。
         */
        if (spec.auth() && spec.credential() != null) {
            CredentialSource source = spec.credential();
            auth.addArg("type", source.type().name());
            if (source.tokenKey() != null)
                auth.addArg("tokenKey", source.tokenKey());
            if (source.csrfKey() != null)
                auth.addArg("csrfKey", source.csrfKey());
        }

        filters.add(auth);

        // 请求体解密
        if (spec.requestDecrypt()) {
            FilterDefinition decrypt = new FilterDefinition();
            decrypt.setName(DECRYPT_FILTER);
            filters.add(decrypt);
        }

        // 路径截断
        if (spec.stripParts() > 0) {
            FilterDefinition strip = new FilterDefinition();
            strip.setName(STRIP_PREFIX);
            strip.addArg("parts", String.valueOf(spec.stripParts()));
            filters.add(strip);
        }

        // 响应体加密
        if (spec.responseEncrypt()) {
            FilterDefinition encrypt = new FilterDefinition();
            encrypt.setName(ENCRYPT_FILTER);
            filters.add(encrypt);
        }

        definition.setFilters(filters);

        if (log.isDebugEnabled())
            log.debug("[gateway]-webflux-转换路由 name={} path={} uri={} filters={}",
                    spec.name(), spec.path(), definition.getUri(),
                    filters.stream().map(FilterDefinition::getName).toList());

        return definition;
    }
}
