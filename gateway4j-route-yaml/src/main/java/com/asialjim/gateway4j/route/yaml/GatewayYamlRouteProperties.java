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
package com.asialjim.gateway4j.route.yaml;

import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.route.yaml.config.GatewayRouteProperty;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 从 {@code application.yml} 读路由。
 *
 * <pre>
 * gateway:
 *   routes:
 *     - name: user-service
 *       path: /api/user/**
 *       service: user-service
 *       stripParts: 2
 *       auth: true
 *       desc: 用户中心
 * </pre>
 *
 * <p><b>与 {@code gateway.polling.*} / {@code gateway.identity.*} 共存</b>：
 * 三个 {@code @ConfigurationProperties} 类都用 {@code prefix = "gateway"}，
 * 但各自只声明自己的字段——Spring 的松散绑定会各取所需，不会互相干扰。
 *
 * @author Asial Jim
 */
@Data
@ConfigurationProperties(prefix = "gateway")
public class GatewayYamlRouteProperties {

    private List<GatewayRouteProperty> routes = new ArrayList<>();

    /**
     * 转成不可变路由列表。
     *
     * @return 路由声明列表
     */
    public List<RouteSpec> toSpecs() {
        return this.routes.stream().map(GatewayRouteProperty::toSpec).toList();
    }
}
