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

import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;

import java.util.List;

/**
 * 从 YAML 配置读路由。
 *
 * <h2>推送 vs 轮询</h2>
 *
 * <p>{@link #subscribe} 返回 <b>{@code true}</b>：监听 Spring 的
 * {@code EnvironmentChangeEvent}，不轮询。
 *
 * <p>YAML 文件本身变了需要重启，但 {@code EnvironmentChangeEvent} 会在这些情况触发：
 * <ul>
 *   <li>Spring Cloud Config Server 推送新配置</li>
 *   <li>Nacos / Consul 引入的远程配置片段变化</li>
 *   <li>{@code /actuator/refresh} 刷新 {@code @RefreshScope} Bean</li>
 * </ul>
 *
 * <p><b>所以 YAML starter 在接入配置中心时也有热更新能力</b>——它不知道也不关心
 * 配置从哪来，那是 Spring {@code Environment} 的事。
 *
 * <h2>为什么 load() 里重新 bind</h2>
 *
 * <p>{@code EnvironmentChangeEvent} 触发的 refresh 只重建 {@code @ConfigurationProperties}
 * Bean，而 {@link #properties} 这个引用可能是旧的。所以每次 {@code load()} 都从
 * {@code Environment} 重新绑定一次——保证读到的是最新值。
 *
 * @author Asial Jim
 */
@Slf4j
public class YamlRouteSource implements RouteSource, ApplicationListener<EnvironmentChangeEvent> {

    private final Environment environment;
    private volatile RouteChangeCallback callback;

    public YamlRouteSource(Environment environment) {
        this.environment = environment;
    }

    @Override
    public List<RouteSpec> load() {
        // 每次重新绑定：EnvironmentChangeEvent 之后 Environment 变了，但字段引用可能是旧的
        GatewayYamlRouteProperties current = Binder.get(this.environment)
                .bind("gateway", GatewayYamlRouteProperties.class)
                .orElseGet(GatewayYamlRouteProperties::new);

        List<RouteSpec> specs = current.toSpecs();

        if (log.isDebugEnabled())
            log.debug("[gateway]-yaml-加载-{} 条路由", specs.size());

        return specs;
    }

    @Override
    public boolean subscribe(RouteChangeCallback callback) {
        this.callback = callback;
        // 由 Spring 事件驱动，不轮询
        return true;
    }

    @Override
    public String sourceId() {
        return "yaml:application.yaml";
    }

    @Override
    public void onApplicationEvent(EnvironmentChangeEvent event) {
        RouteChangeCallback cb = this.callback;
        if (cb == null) {
            log.debug("[gateway]-yaml-环境变更但尚未订阅，忽略");
            return;
        }

        log.debug("[gateway]-yaml-环境变更，触发重载 keys={}", event.getKeys());
        cb.onChange();
    }
}
