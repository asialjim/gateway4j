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
package com.asialjim.gateway4j.route.yaml.config;

import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.yaml.GatewayYamlRouteProperties;
import com.asialjim.gateway4j.route.yaml.YamlRouteSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * YAML 介质的自动配置。
 *
 * <p>{@code @ConditionalOnMissingBean} 让使用方可以自己提供 {@link RouteSource} 覆盖它。
 *
 * <p>三个介质 starter 是互斥的——同时引两个会注册两个 {@code RouteSource} Bean，
 * 由栈 starter 里的冲突检测报错。
 *
 * @author Asial Jim
 */
@Slf4j
@AutoConfiguration
@EnableConfigurationProperties(GatewayYamlRouteProperties.class)
public class GatewayYamlAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(RouteSource.class)
    public RouteSource yamlRouteSource(Environment environment, GatewayYamlRouteProperties properties) {
        log.debug("[gateway]-装配-YAML 路由来源 routes={}", properties.getRoutes().size());
        return new YamlRouteSource(environment);
    }
}
