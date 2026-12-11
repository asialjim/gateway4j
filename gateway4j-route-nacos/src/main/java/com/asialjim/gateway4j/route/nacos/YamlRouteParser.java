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
package com.asialjim.gateway4j.route.nacos;

import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.route.yaml.config.GatewayRouteProperty;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

/**
 * 把 Nacos 里的 YAML 文本解析成路由列表。
 *
 * <p>复用 YAML 介质的 {@link GatewayRouteProperty} 模型——两个介质的配置结构完全一致，
 * 只是"从哪读"不同。这样使用方在 YAML 和 Nacos 之间切换时，配置内容不用改。
 *
 * <h2>解析路径</h2>
 *
 * <p>YAML 文本 → SnakeYAML 得到嵌套 {@code Map} → Jackson 转 {@code List<GatewayRouteProperty>}
 * → 每个转成不可变的 {@link RouteSpec}（构造器做校验）。
 *
 * <p><b>为什么不用 Spring 的 Binder</b>：{@code Binder} 需要扁平的
 * {@code ConfigurationPropertySource}（{@code gateway.routes[0].name} 这种形式），
 * 而 SnakeYAML 给的是嵌套 Map。虽然 {@code ConfigurationPropertySources.from(...)}
 * 理论上能适配，但实测对 {@code List<Map>} 的绑定不稳定——Jackson 直接转更直接。
 *
 * @author Asial Jim
 */
final class YamlRouteParser {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private YamlRouteParser() {
    }

    /**
     * 解析 YAML 文本。
     *
     * <p>期望结构：
     * <pre>
     * gateway:
     *   routes:
     *     - name: user-service
     *       path: /api/user/**
     *       ...
     * </pre>
     *
     * @param yaml YAML 文本
     * @return 路由列表；文本为空时返回空列表
     * @throws IllegalArgumentException YAML 格式错误或路由配置非法
     */
    static List<RouteSpec> parse(String yaml) {
        if (yaml == null || yaml.isBlank())
            return List.of();

        Object root;
        try {
            root = new Yaml().load(yaml);
        } catch (Exception e) {
            throw new IllegalArgumentException("Nacos 配置解析失败: " + e.getMessage(), e);
        }

        if (root == null)
            return List.of();

        if (!(root instanceof Map<?, ?> map))
            throw new IllegalArgumentException("Nacos 配置根节点必须是对象，实际 " + root.getClass().getSimpleName());

        Object gateway = map.get("gateway");
        if (!(gateway instanceof Map<?, ?> gatewayMap))
            return List.of();

        Object routes = gatewayMap.get("routes");
        if (!(routes instanceof List<?> routeList) || routeList.isEmpty())
            return List.of();

        List<GatewayRouteProperty> properties;
        try {
            properties = MAPPER.convertValue(routeList, new TypeReference<List<GatewayRouteProperty>>() { });
        } catch (Exception e) {
            throw new IllegalArgumentException("路由配置结构不合法: " + e.getMessage(), e);
        }

        // toSpec() 里的 RouteSpec 构造器做校验（path 必须以 / 开头等）
        return properties.stream().map(GatewayRouteProperty::toSpec).toList();
    }
}
