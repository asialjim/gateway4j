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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 一批路由的校验。
 *
 * <p><b>单条路由的合法性在 {@link RouteSpec} 的构造器里</b>——非法路由根本创建不出来，
 * 所以这里只处理"跨路由"的问题。
 *
 * <p>默认实现只检查 {@code name} 重复：{@code RouteDefinition.id} 重复时 Spring Cloud Gateway
 * 的行为是未定义的（可能覆盖，可能都不生效），最终哪条生效取决于内部哈希顺序——那种
 * "线上偶发 404、本地复现不了"的故障。
 *
 * @author Asial Jim
 */
@FunctionalInterface
public interface RouteValidator {

    /**
     * 校验一批路由。
     *
     * @param routes 待校验的路由
     * @return 校验通过的路由（可以实现过滤逻辑，但默认实现是原样返回）
     * @throws RouteLoadException 校验失败
     */
    List<RouteSpec> validate(List<RouteSpec> routes) throws RouteLoadException;

    /**
     * 默认实现：检查 name 重复，其余原样通过。
     *
     * @return 校验器
     */
    static RouteValidator standard() {
        return routes -> {
            if (routes == null)
                throw RouteLoadException.invalid("路由列表为 null");

            Set<String> seen = new HashSet<>(routes.size());
            for (RouteSpec spec : routes) {
                if (!seen.add(spec.name()))
                    throw RouteLoadException.duplicated(spec.name());
            }
            return routes;
        };
    }

    /** 什么都不校验（测试用） */
    static RouteValidator none() {
        return routes -> routes;
    }
}
