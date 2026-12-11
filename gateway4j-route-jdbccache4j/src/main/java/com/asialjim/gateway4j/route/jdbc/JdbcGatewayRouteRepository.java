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
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/**
 * 默认的 JDBC 实现 —— 对应 {@code db/gateway4j-schema.sql} 里的 {@code gateway_route} 表。
 *
 * <p>只查一次全表，不做分页：路由是"配置数据"，几千条已经是极限，
 * 且读的频率由 {@code JdbcCache4jRouteSource} 的缓存策略控制。
 *
 * @author Asial Jim
 */
@Slf4j
public class JdbcGatewayRouteRepository implements GatewayRouteRepository {

    private static final String SELECT_ALL = """
            SELECT name, path, service, strip_parts, auth,
                   request_decrypt, response_encrypt, fallback, route_order, description
              FROM gateway_route
             WHERE enabled = 1
             ORDER BY route_order, name
            """;

    private final JdbcTemplate jdbc;

    public JdbcGatewayRouteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<RouteSpec> findAllEnabled() {
        long start = System.nanoTime();

        List<RouteSpec> routes = this.jdbc.query(SELECT_ALL, (rs, rowNum) -> new RouteSpec(
                rs.getString("name"),
                rs.getString("path"),
                rs.getString("service"),
                rs.getInt("strip_parts"),
                rs.getBoolean("auth"),
                rs.getBoolean("request_decrypt"),
                rs.getBoolean("response_encrypt"),
                rs.getBoolean("fallback"),
                rs.getInt("route_order"),
                rs.getString("description")));

        if (log.isDebugEnabled())
            log.debug("[gateway]-jdbc-查询路由-{} 条 耗时={}ms",
                    routes.size(), (System.nanoTime() - start) / 1_000_000);

        return routes;
    }
}
