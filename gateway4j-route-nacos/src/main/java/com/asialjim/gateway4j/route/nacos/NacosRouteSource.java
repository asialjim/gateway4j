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

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.AbstractListener;
import com.alibaba.nacos.api.exception.NacosException;
import com.asialjim.gateway4j.error.RouteLoadException;
import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.route.nacos.config.GatewayNacosProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 从 Nacos 配置中心读路由。
 *
 * <h2>推送，不轮询</h2>
 *
 * <p>{@link #subscribe} 注册 Nacos 的 {@code Listener} 后返回 {@code true}——
 * {@code RouteLoader} 不再轮询。
 *
 * <h2>推送内容不用，只当信号</h2>
 *
 * <p>{@code receiveConfigInfo} 已经带着新的配置内容了，但<b>不用它</b>：
 * <ul>
 *   <li>推送内容可能是空串（Nacos 在删除场景下）</li>
 *   <li>从推送到现在，配置可能又变了一次</li>
 *   <li>客户端版本的推送内容可能为 {@code null}</li>
 * </ul>
 *
 * <p>所以推送只当"叫你去看"的信号，真正的数据永远从 {@link #load()} 重新拉。
 * 这样即使推送内容丢了、错了，最终状态也是对的。
 *
 * <h2>连接失败怎么办</h2>
 *
 * <p>{@link #subscribe} 里连不上就返回 {@code false}——{@code RouteLoader} 会先按
 * {@code PollingPolicy} 轮询兜底，不因为"推送没订上"就让路由冻住。
 *
 * @author Asial Jim
 */
@Slf4j
public class NacosRouteSource implements RouteSource, AutoCloseable {

    private final GatewayNacosProperties properties;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile ConfigService configService;

    public NacosRouteSource(GatewayNacosProperties properties) {
        this.properties = properties;
    }

    /**
     * 供测试注入现成的 {@link ConfigService}。
     *
     * <p>包级可见——生产代码只能用上面那个构造器，走 {@link NacosFactory}。
     * 不暴露成 public 是为了不让使用方误以为可以自己管连接。
     */
    NacosRouteSource(GatewayNacosProperties properties, ConfigService configService) {
        this.properties = properties;
        this.configService = configService;
    }

    @Override
    public List<RouteSpec> load() {
        ConfigService service = configService();

        String yaml;
        try {
            yaml = service.getConfig(
                    this.properties.getDataId(),
                    this.properties.getGroup(),
                    this.properties.getTimeoutMs());
        } catch (NacosException e) {
            throw new RouteLoadException("从 Nacos 读取配置失败 dataId=%s group=%s"
                    .formatted(this.properties.getDataId(), this.properties.getGroup()), e);
        }

        if (yaml == null) {
            throw new RouteLoadException("Nacos 里没有这个配置 dataId=%s group=%s"
                    .formatted(this.properties.getDataId(), this.properties.getGroup()));
        }

        List<RouteSpec> routes = YamlRouteParser.parse(yaml);

        if (log.isDebugEnabled())
            log.debug("[gateway]-nacos-加载-{} 条路由 dataId={}", routes.size(), this.properties.getDataId());

        return routes;
    }

    @Override
    public boolean subscribe(RouteChangeCallback callback) {
        try {
            configService().addListener(
                    this.properties.getDataId(),
                    this.properties.getGroup(),
                    new AbstractListener() {
                        @Override
                        public void receiveConfigInfo(String configInfo) {
                            // 只发信号，内容不用——见类注释
                            log.debug("[gateway]-nacos-收到推送，触发重载 dataId={}",
                                    properties.getDataId());
                            callback.onChange();
                        }
                    });

            log.debug("[gateway]-nacos-已订阅 dataId={} group={}",
                    this.properties.getDataId(), this.properties.getGroup());
            return true;

        } catch (Throwable e) {
            // 订不上就让 RouteLoader 轮询兜底，不因为推送失败让路由冻住
            log.warn("[gateway]-nacos-订阅失败，回退到轮询 dataId={}",
                    this.properties.getDataId(), e);
            return false;
        }
    }

    @Override
    public String sourceId() {
        return "nacos:%s/%s".formatted(this.properties.getGroup(), this.properties.getDataId());
    }

    /** 懒创建 ConfigService —— 首次 load 或 subscribe 时才连 */
    private ConfigService configService() {
        ConfigService service = this.configService;
        if (service != null)
            return service;

        synchronized (this) {
            if (this.configService != null)
                return this.configService;

            if (this.closed.get())
                throw new RouteLoadException("NacosRouteSource 已关闭");

            try {
                Properties props = new Properties();
                props.setProperty("serverAddr", this.properties.getServerAddr());
                if (StringUtils.hasText(this.properties.getNamespace()))
                    props.setProperty("namespace", this.properties.getNamespace());
                if (StringUtils.hasText(this.properties.getUsername()))
                    props.setProperty("username", this.properties.getUsername());
                if (StringUtils.hasText(this.properties.getPassword()))
                    props.setProperty("password", this.properties.getPassword());

                this.configService = NacosFactory.createConfigService(props);
                log.debug("[gateway]-nacos-ConfigService 已创建 serverAddr={}",
                        this.properties.getServerAddr());

                return this.configService;

            } catch (NacosException e) {
                throw new RouteLoadException("创建 Nacos ConfigService 失败 serverAddr="
                        + this.properties.getServerAddr(), e);
            }
        }
    }

    @Override
    public void close() {
        this.closed.set(true);
    }
}
