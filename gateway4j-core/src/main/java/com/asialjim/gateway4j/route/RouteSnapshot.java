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

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 某一时刻的完整路由集。
 *
 * <p>快照是 {@code RouteLoader} 的唯一写点——{@link RouteLoader#reload()} 构建一个全新的
 * 快照，然后原子替换引用。读线程拿到的要么是旧快照，要么是新快照，永远不会是半个。
 *
 * <h2>为什么同时存 routes 和 compiled</h2>
 *
 * <p>{@code compiled} 是加载时预编译的 {@link RoutePattern}，请求路径上直接复用——
 * 每次匹配只做一次正则，不做字符串解析。
 *
 * <p>存两份而不是只存 compiled，是因为 {@link #routes()} 是适配层的常用入口
 * （转 {@code RouteDefinition} / 拼日志），每次都 {@code map(CompiledRoute::spec)}
 * 会产生多余的对象。两份引用的是同一批 {@link RouteSpec}，内存代价可以忽略。
 *
 * @param version  单调递增，由 {@link RouteLoader} 分配。用于日志追溯和跨节点对比
 * @param loadedAt 加载时刻
 * @param routes   路由声明（不可变）
 * @param compiled 编译后的路由（与 {@code routes} 一一对应、顺序一致）
 * @param sourceId 来源标识，如 {@code nacos:DEFAULT_GROUP/route.yaml}
 * @author Asial Jim
 */
public record RouteSnapshot(
        long version,
        Instant loadedAt,
        List<RouteSpec> routes,
        List<CompiledRoute> compiled,
        String sourceId
) {

    public RouteSnapshot {
        Objects.requireNonNull(loadedAt, "loadedAt 不能为空");
        Objects.requireNonNull(sourceId, "sourceId 不能为空");

        // 防御性拷贝：外部拿 routes() 想 add 会得到 UnsupportedOperationException，
        // 而不是悄悄改坏共享状态
        routes = List.copyOf(routes);
        compiled = List.copyOf(compiled);

        if (routes.size() != compiled.size())
            throw new IllegalArgumentException(
                    "routes 与 compiled 长度不一致: %d vs %d".formatted(routes.size(), compiled.size()));

        /*
         * 按 order 稳定排序 —— 这里排一次，比每次请求都排便宜得多。
         *
         * 为什么必须有：
         *   WebFlux 栈把 order 交给 SCC（RouteDefinition.setOrder），SCC 会排序；
         *   WebMVC 栈是 match() 里的线性遍历，没有这一步就完全忽略 order。
         *   同一份配置在两套栈上匹配到不同路由，是绝不该发生的事。
         *
         * 为什么两个 list 要一起排：
         *   routes 与 compiled 是按下标配对的，只排一个会让它们错位。
         *   用索引数组排序再重建，保证配对关系不丢。
         *
         * 排序是稳定的（List.sort 保证），order 相同的路由保持声明顺序。
         */
        if (routes.size() > 1) {
            // lambda 只能捕获 effectively-final，先把入参转成局部 final 变量
            final List<RouteSpec> originalRoutes = routes;

            Integer[] indices = new Integer[originalRoutes.size()];
            for (int i = 0; i < indices.length; i++)
                indices[i] = i;

            java.util.Arrays.sort(indices,
                    java.util.Comparator.comparingInt(i -> originalRoutes.get(i).order()));

            List<RouteSpec> sortedRoutes = new java.util.ArrayList<>(originalRoutes.size());
            List<CompiledRoute> sortedCompiled = new java.util.ArrayList<>(compiled.size());

            for (int i : indices) {
                sortedRoutes.add(routes.get(i));
                sortedCompiled.add(compiled.get(i));
            }

            routes = List.copyOf(sortedRoutes);
            compiled = List.copyOf(sortedCompiled);
        }
    }

    public static RouteSnapshot empty(String sourceId) {
        return new RouteSnapshot(0L, Instant.EPOCH, List.of(), List.of(), sourceId);
    }

    public int size() {
        return this.routes.size();
    }

    public boolean isEmpty() {
        return this.routes.isEmpty();
    }

    /**
     * 按请求路径匹配第一条路由。
     *
     * <p><b>线性遍历。</b> 几千条路由的全量遍历在微秒级（{@link RoutePattern} 是预编译的正则），
     * 对比一次 Redis 查询（几百微秒）可以忽略。
     *
     * <p>如果路由真的到了几万条，可以在 {@link RoutePattern} 里加前缀索引
     * （按第一段路径分组），把全量扫描降到子集扫描。当前不做——没有实际场景需要。
     *
     * @param requestPath 请求路径，如 {@code /api/user/123}
     * @return 命中的路由；没有匹配返回 {@link java.util.Optional#empty()}
     */
    public java.util.Optional<CompiledRoute> match(String requestPath) {
        for (CompiledRoute route : this.compiled) {
            if (route.matches(requestPath))
                return java.util.Optional.of(route);
        }
        return java.util.Optional.empty();
    }
}
