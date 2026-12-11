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

import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.jdbc.GatewayRouteRepository;
import com.asialjim.gateway4j.route.jdbc.JdbcCache4jRouteSource;
import com.asialjim.gateway4j.route.jdbc.JdbcGatewayRouteRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * JDBC + cache4j 介质的自动配置。
 *
 * <p>装配顺序：
 * <pre>
 *   DataSource（应用提供）
 *        ↓
 *   JdbcTemplate → JdbcGatewayRouteRepository
 *        ↓
 *   CacheManager（cache4j 提供）→ JdbcCache4jRouteSource → RouteSource
 * </pre>
 *
 * <p><b>CacheManager 是必需的</b>——这个介质的存在意义就是用 cache4j 挡住数据库压力。
 * 没有 CacheManager 就不装配，让使用方知道"你引了 cache4j 介质但没配缓存"。
 *
 * @author Asial Jim
 */
@Slf4j
@AutoConfiguration
@ConditionalOnClass({JdbcTemplate.class, CacheManager.class})
@EnableConfigurationProperties(GatewayJdbcCache4jProperties.class)
public class GatewayJdbcCache4jAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public GatewayRouteRepository gatewayRouteRepository(DataSource dataSource) {
        log.debug("[gateway]-装配-JDBC 路由仓库");
        return new JdbcGatewayRouteRepository(new JdbcTemplate(dataSource));
    }

    /**
     * 路由来源。
     *
     * <p>{@code @ConditionalOnBean(CacheManager.class)}：没有缓存管理器就不装配——
     * 这个介质的价值就是缓存，没它就退化成一个更慢的 JDBC 实现，没有意义。
     */
    @Bean
    @ConditionalOnMissingBean(RouteSource.class)
    @ConditionalOnBean(CacheManager.class)
    public RouteSource jdbcCache4jRouteSource(GatewayRouteRepository repository,
                                              CacheManager cacheManager) {
        log.debug("[gateway]-装配-JDBC+cache4j 路由来源");
        return new JdbcCache4jRouteSource(repository, cacheManager);
    }
}
