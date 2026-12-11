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

import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import com.asialjim.gateway4j.error.RouteLoadException;
import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.route.nacos.config.GatewayNacosProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link NacosRouteSource} 的行为测试。
 *
 * <p>全部用 mock 的 {@link ConfigService}——这里要验的是"网关怎么用 Nacos"，
 * 不是 Nacos 本身。真连一个 Nacos 只能证明网络通，证明不了这些语义。
 *
 * @author Asial Jim
 */
class NacosRouteSourceTest {

    private static final String YAML = """
            gateway:
              routes:
                - name: user
                  path: /user/**
                  service: http://user-svc
                  stripParts: 1
                - name: order
                  path: /order/**
                  service: http://order-svc
                  auth: true
            """;

    private static GatewayNacosProperties props() {
        GatewayNacosProperties p = new GatewayNacosProperties();
        p.setDataId("gateway-routes.yaml");
        p.setGroup("DEFAULT_GROUP");
        p.setTimeoutMs(3000);
        return p;
    }

    @Test
    @DisplayName("load 把 Nacos 里的 YAML 解析成路由")
    void loadParsesYaml() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        when(mock.getConfig(any(), any(), anyLong())).thenReturn(YAML);

        List<RouteSpec> routes = new NacosRouteSource(props(), mock).load();

        assertEquals(2, routes.size());
        assertEquals("user", routes.get(0).name());
        assertEquals("/user/**", routes.get(0).path());
        assertEquals("http://user-svc", routes.get(0).service());
        assertEquals(1, routes.get(0).stripParts());
        assertFalse(routes.get(0).auth());

        assertEquals("order", routes.get(1).name());
        assertTrue(routes.get(1).auth());
    }

    @Test
    @DisplayName("load 用的是配置里的 dataId / group / timeout")
    void loadUsesConfiguredCoordinates() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        when(mock.getConfig(any(), any(), anyLong())).thenReturn(YAML);

        GatewayNacosProperties p = props();
        p.setDataId("my-routes.yaml");
        p.setGroup("MY_GROUP");
        p.setTimeoutMs(7777);

        new NacosRouteSource(p, mock).load();

        verify(mock).getConfig("my-routes.yaml", "MY_GROUP", 7777);
    }

    @Test
    @DisplayName("配置不存在时抛 RouteLoadException，不是返回空列表")
    void loadThrowsWhenConfigMissing() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        when(mock.getConfig(any(), any(), anyLong())).thenReturn(null);

        /*
         * 为什么不能返回空列表：
         * RouteLoader.reload() 是全有或全无——空列表会被当成"合法的空路由表"，
         * 把现有路由全清掉。配置读不到是故障，不是"网关不该有路由"。
         */
        RouteLoadException e = assertThrows(RouteLoadException.class,
                () -> new NacosRouteSource(props(), mock).load());

        assertTrue(e.getMessage().contains("没有这个配置"), e.getMessage());
    }

    @Test
    @DisplayName("Nacos 抛异常时包装成 RouteLoadException，保留原因")
    void loadWrapsNacosException() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        when(mock.getConfig(any(), any(), anyLong()))
                .thenThrow(new NacosException(500, "server unavailable"));

        RouteLoadException e = assertThrows(RouteLoadException.class,
                () -> new NacosRouteSource(props(), mock).load());

        assertNotNull(e.getCause());
        assertInstanceOf(NacosException.class, e.getCause());
        assertTrue(e.getMessage().contains("gateway-routes.yaml"), e.getMessage());
    }

    @Test
    @DisplayName("subscribe 注册 listener 后返回 true")
    void subscribeReturnsTrueOnSuccess() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        NacosRouteSource source = new NacosRouteSource(props(), mock);

        assertTrue(source.subscribe(() -> { }));

        ArgumentCaptor<Listener> captor = ArgumentCaptor.forClass(Listener.class);
        verify(mock).addListener(eq("gateway-routes.yaml"), eq("DEFAULT_GROUP"), captor.capture());
        assertNotNull(captor.getValue());
    }

    @Test
    @DisplayName("subscribe 失败返回 false —— 让 RouteLoader 用轮询兜底")
    void subscribeReturnsFalseOnFailure() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        doThrow(new NacosException(500, "cannot subscribe"))
                .when(mock).addListener(any(), any(), any());

        /*
         * 不能抛异常：RouteLoader.subscribe() 拿到 false 会继续轮询。
         * 抛异常会让整个 reload 流程中断，路由冻在旧快照上。
         */
        assertFalse(new NacosRouteSource(props(), mock).subscribe(() -> { }));
    }

    @Test
    @DisplayName("Nacos 推送时只当信号，回调不带内容")
    void listenerTriggersCallback() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        AtomicInteger fired = new AtomicInteger();

        new NacosRouteSource(props(), mock).subscribe(fired::incrementAndGet);

        ArgumentCaptor<Listener> captor = ArgumentCaptor.forClass(Listener.class);
        verify(mock).addListener(any(), any(), captor.capture());

        // 推什么都不重要——哪怕推空串、推错的内容，都只触发一次重载
        captor.getValue().receiveConfigInfo("");
        captor.getValue().receiveConfigInfo("完全不是 YAML");
        captor.getValue().receiveConfigInfo(null);

        assertEquals(3, fired.get());
    }

    @Test
    @DisplayName("sourceId 带 group 和 dataId，能在日志里定位")
    void sourceIdFormat() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        GatewayNacosProperties p = props();
        p.setGroup("GW");
        p.setDataId("routes.yaml");

        assertEquals("nacos:GW/routes.yaml", new NacosRouteSource(p, mock).sourceId());
    }

    @Test
    @DisplayName("同一实例多次 load 复用同一个 ConfigService")
    void reusesConfigService() throws NacosException {
        ConfigService mock = mock(ConfigService.class);
        when(mock.getConfig(any(), any(), anyLong())).thenReturn(YAML);

        NacosRouteSource source = new NacosRouteSource(props(), mock);

        source.load();
        source.load();
        source.load();

        // 三次 load，三次 getConfig —— 但 ConfigService 实例是同一个（没重建连接）
        verify(mock, times(3)).getConfig(any(), any(), anyLong());
    }
}
