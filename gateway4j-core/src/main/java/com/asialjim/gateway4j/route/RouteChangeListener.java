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

/**
 * 路由变更监听器。
 *
 * <p>两套栈的响应方式不同：
 * <ul>
 *   <li><b>WebMVC</b>：什么都不用做——{@code DynamicRouteFunction} 每次请求都读
 *       {@code RouteLoader.current()}，快照一换，下次请求自然用新的（<b>拉模型</b>）</li>
 *   <li><b>WebFlux</b>：必须发布 {@code RefreshRoutesEvent}，让 Spring Cloud Gateway
 *       重建路由表（<b>推模型</b>）</li>
 * </ul>
 *
 * <p><b>通知在快照替换之后发</b>——监听者读 {@code loader.current()} 时拿到的已经是新快照。
 *
 * @author Asial Jim
 */
@FunctionalInterface
public interface RouteChangeListener {

    /**
     * 路由已变更。
     *
     * <p>实现不要在这里做耗时操作——它跑在 {@code RouteLoader} 的加载线程上，
     * 阻塞会推迟后续的监听器。
     *
     * @param snapshot 新的快照（已经是 {@code RouteLoader.current()} 返回的实例）
     */
    void onRouteChanged(RouteSnapshot snapshot);
}
