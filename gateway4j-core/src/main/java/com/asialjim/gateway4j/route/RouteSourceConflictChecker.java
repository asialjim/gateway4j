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

import java.util.List;
import java.util.stream.Collectors;

/**
 * 检测多个 {@link RouteSource} 并存 —— 介质 starter 是互斥的。
 *
 * <h2>为什么互斥而不是自动合并</h2>
 *
 * <p>合并策略没有普适答案：
 * <pre>
 *   YAML 里有 user-service，数据库里也有
 *     → 后者覆盖前者？前者优先？报错？两条都生效（id 冲突）？
 * </pre>
 *
 * <p>四种策略都有人需要。库选一个就是替使用者做决定，而且选错了很难改——
 * 已经有人在依赖这个行为了。
 *
 * <p><b>需要合并时自己写</b>，十几行：
 * <pre>{@code
 * class CompositeRouteSource implements RouteSource {
 *     public List<RouteSpec> load() {
 *         Map<String, RouteSpec> merged = new LinkedHashMap<>();
 *         for (RouteSource s : delegates)
 *             for (RouteSpec r : s.load())
 *                 merged.put(r.name(), r);      // 后覆盖前
 *         return List.copyOf(merged.values());
 *     }
 * }
 * }</pre>
 *
 * <h2>为什么在启动期就失败</h2>
 *
 * <p>如果有多个 {@code RouteSource} Bean，Spring 的注入会报"expected single matching
 * bean"——那个信息指向 {@code RouteLoader} 的构造器，使用者要自己推断"我是不是多引了
 * 一个 starter"。这里提前报，错误信息直接说清是哪两个。
 *
 * @author Asial Jim
 */
public final class RouteSourceConflictChecker {

    private final RouteSource resolved;

    private RouteSourceConflictChecker(RouteSource resolved) {
        this.resolved = resolved;
    }

    /**
     * 校验并返回唯一的 {@link RouteSource}。
     *
     * @param sources 容器里所有的 {@code RouteSource} Bean
     * @return 唯一的那个
     * @throws IllegalStateException 数量不为 1
     */
    public static RouteSourceConflictChecker of(List<RouteSource> sources) {
        if (sources == null || sources.isEmpty())
            throw new IllegalStateException(
                    "没有找到任何 RouteSource。gateway4j 需要一个路由来源——"
                    + "引一个介质 starter（yaml / nacos / jdbccache4j），或者自己实现 RouteSource。");

        if (sources.size() > 1) {
            String names = sources.stream()
                    .map(RouteSource::sourceId)
                    .collect(Collectors.joining("、"));

            throw new IllegalStateException(
                    "同时存在多个 RouteSource: [" + names + "]。\n"
                    + "gateway4j 的介质 starter 是互斥的，只能引一个。\n"
                    + "如果确实需要组合多种来源，请自己实现一个 RouteSource 合并它们——"
                    + "库不替你决定合并策略（覆盖 / 追加 / 优先级），因为没有普适答案。");
        }

        return new RouteSourceConflictChecker(sources.getFirst());
    }

    /** 校验通过的来源 */
    public RouteSource resolved() {
        return this.resolved;
    }
}
