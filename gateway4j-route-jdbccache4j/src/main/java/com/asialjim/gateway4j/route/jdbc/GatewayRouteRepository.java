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
package com.asialjim.gateway4j.route.jdbc;

import com.asialjim.gateway4j.route.RouteSpec;

import java.util.List;

/**
 * 路由表的读写契约。
 *
 * <p>库提供一份默认的 JDBC 实现（{@code JdbcGatewayRouteRepository}），
 * 但你可以自己实现——比如换成 MyBatis、JPA，或者读一个视图。
 *
 * <p><b>只要求 {@link #findAllEnabled()}</b>：读出来是网关运行需要的能力。
 * 写操作（增删改）属于管理后台，网关不需要，库也不定义。
 *
 * @author Asial Jim
 */
@FunctionalInterface
public interface GatewayRouteRepository {

    /**
     * 读出所有启用的路由。
     *
     * <p><b>允许阻塞。</b> 由 {@code RouteLoader} 在独立线程上调用。
     *
     * @return 路由列表，包含 {@code enabled = 0} 的会被过滤掉
     */
    List<RouteSpec> findAllEnabled();
}
