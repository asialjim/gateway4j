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
package com.asialjim.gateway4j.route;

import com.asialjim.gateway4j.error.RouteLoadException;

import java.util.List;

/**
 * 路由来源 —— {@code gateway4j} 唯一要求使用方实现的接口。
 *
 * <p>Nacos、MySQL、Redis、本地文件、自研配置中心——都行。{@code gateway4j-core}
 * 不认识其中任何一个。
 *
 * <h2>实现要点</h2>
 *
 * <ul>
 *   <li>{@link #load()} <b>可以直接阻塞</b>。{@code RouteLoader} 保证它跑在独立的单线程
 *       executor 上，不占请求线程</li>
 *   <li>加载失败就抛 {@link RouteLoadException}——{@code RouteLoader} 会保留旧快照，
 *       网关继续用旧路由服务</li>
 *   <li>{@link #subscribe} 返回 {@code true} 表示"这次真的订上了"，库不再轮询；
 *       返回 {@code false} 则按 {@link PollingPolicy} 轮询</li>
 * </ul>
 *
 * <h2>为什么 subscribe 返回 boolean 而不是 isPushSupported</h2>
 *
 * <p>有些介质"支持推送但当前没连上"——配置中心还在握手、连接正在重连。返回值表达的是
 * <b>这次真的订上了没有</b>，比静态能力声明准确。介质实现可以这样：
 *
 * <pre>{@code
 * public boolean subscribe(RouteChangeCallback callback) {
 *     try {
 *         configService.addListener(..., info -> callback.onChange());
 *         return true;              // 订上了，库不轮询
 *     } catch (Exception e) {
 *         reconnectLater();         // 后台重连
 *         return false;             // 让库先轮询兜底
 *     }
 * }
 * }</pre>
 *
 * <p>后台重连成功后通过 callback 补一次通知，路由状态就同步了。
 *
 * @author Asial Jim
 */
public interface RouteSource {

    /**
     * 拉一次全量路由。
     *
     * <p><b>允许阻塞。</b> 跑在独立线程池上，不占请求线程。
     *
     * @return 路由列表，不能是 {@code null}（空列表可以，会被 {@code RouteValidator} 处理）
     * @throws RouteLoadException 介质不可达、返回格式非法
     */
    List<RouteSpec> load() throws RouteLoadException;

    /**
     * 订阅变更。
     *
     * <p>默认返回 {@code false}：不支持推送的介质（轮询数据库、读本地文件）什么都不用做，
     * {@code RouteLoader} 会按 {@link PollingPolicy} 轮询 {@link #load()}。
     *
     * @param callback 变更时调用。实现方只需发信号，具体加载由 {@code RouteLoader} 负责
     * @return {@code true} 订阅成功，库不再轮询；{@code false} 让库轮询兜底
     */
    default boolean subscribe(RouteChangeCallback callback) {
        return false;
    }

    /**
     * 介质标识，用于日志与快照溯源。
     *
     * <p>建议格式：{@code 介质:定位}，如 {@code nacos:DEFAULT_GROUP/route.yaml}、
     * {@code db:gateway_route}、{@code yaml:application.yaml}。
     *
     * @return 非空标识
     */
    String sourceId();

    /**
     * 变更回调。
     *
     * <p><b>只负责发信号</b>——不要在回调里做加载（那会阻塞调用方的线程）。
     * 调用 {@link #onChange()} 后，{@code RouteLoader} 会在自己的线程池上重新加载。
     */
    @FunctionalInterface
    interface RouteChangeCallback {
        void onChange();
    }
}
