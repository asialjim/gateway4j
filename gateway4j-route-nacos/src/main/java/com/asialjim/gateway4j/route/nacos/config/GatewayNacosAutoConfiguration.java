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
package com.asialjim.gateway4j.route.nacos.config;

import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.nacos.NacosRouteSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Nacos 介质的自动配置。
 *
 * @author Asial Jim
 */
@Slf4j
@AutoConfiguration
@ConditionalOnClass(name = "com.alibaba.nacos.api.config.ConfigService")
@EnableConfigurationProperties(GatewayNacosProperties.class)
public class GatewayNacosAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(RouteSource.class)
    public RouteSource nacosRouteSource(GatewayNacosProperties properties) {
        log.debug("[gateway]-装配-Nacos 路由来源 dataId={} group={} serverAddr={}",
                properties.getDataId(), properties.getGroup(), properties.getServerAddr());
        return new NacosRouteSource(properties);
    }
}
