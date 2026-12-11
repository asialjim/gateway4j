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
package com.asialjim.gateway4j.route.jdbc.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JDBC + cache4j 介质的配置。
 *
 * <p>只有"要不要自己建 Repository"一个开关——表名、SQL 之类交给自定义实现。
 *
 * @author Asial Jim
 */
@Data
@ConfigurationProperties(prefix = "gateway.jdbc")
public class GatewayJdbcCache4jProperties {

    /**
     * 是否注册默认的 {@code JdbcGatewayRouteRepository}（对应 {@code gateway_route} 表）。
     *
     * <p>自己实现了 {@link com.asialjim.gateway4j.route.jdbc.GatewayRouteRepository}
     * 时设为 {@code false}，或者干脆不用管——{@code @ConditionalOnMissingBean} 会退让。
     */
    private boolean defaultRepository = true;
}
