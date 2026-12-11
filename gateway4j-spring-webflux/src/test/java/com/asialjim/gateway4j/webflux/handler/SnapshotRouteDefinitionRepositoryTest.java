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
package com.asialjim.gateway4j.webflux.handler;

import com.asialjim.gateway4j.route.RouteLoader;
import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.route.RouteDefinition;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SnapshotRouteDefinitionRepository} 的行为测试。
 *
 * <p>重点验两件事：
 * <ul>
 *   <li>每次 {@code getRouteDefinitions()} 都读<b>当前</b>快照——不能缓存，否则热更新失效</li>
 *   <li>{@code save/delete} 不抛异常——Actuator 会调它们，抛了会显示成网关故障</li>
 * </ul>
 *
 * @author Asial Jim
 */
class SnapshotRouteDefinitionRepositoryTest {

    private static RouteSpec spec(String name, String path) {
        return new RouteSpec(name, path, "http://svc", 0, true, false, false, false, 0, null);
    }

    /** 可控的 RouteSource —— 每次 load 返回不同的路由，用来验"读的是当前快照" */
    private static class MutableSource implements RouteSource {
        private final AtomicInteger round = new AtomicInteger();
        private volatile List<RouteSpec> routes = List.of(spec("v1", "/v1/**"));

        void set(List<RouteSpec> routes) {
            this.routes = routes;
        }

        @Override
        public List<RouteSpec> load() {
            this.round.incrementAndGet();
            return this.routes;
        }

        @Override
        public boolean subscribe(RouteChangeCallback callback) {
            return false;
        }

        @Override
        public String sourceId() {
            return "test:mutable";
        }
    }

    private record Fixture(RouteLoader loader, SnapshotRouteDefinitionRepository repository) {
    }

    private static Fixture fixture() {
        MutableSource source = new MutableSource();
        RouteLoader loader = new RouteLoader(source);
        loader.start();
        return new Fixture(loader, new SnapshotRouteDefinitionRepository(loader, new RouteDefinitionConverter()));
    }

    @Test
    @DisplayName("getRouteDefinitions 返回当前快照对应的路由定义")
    void returnsCurrentSnapshot() {
        Fixture f = fixture();
        try {
            List<RouteDefinition> defs = f.repository().getRouteDefinitions().collectList().block();

            assertNotNull(defs);
            assertEquals(1, defs.size());
            assertEquals("v1", defs.getFirst().getId());
        } finally {
            f.loader().close();
        }
    }

    @Test
    @DisplayName("热更新后 getRouteDefinitions 返回新路由 —— 说明没有缓存快照")
    void reflectsReload() {
        MutableSource source = new MutableSource();
        RouteLoader loader = new RouteLoader(source);
        loader.start();

        try {
            SnapshotRouteDefinitionRepository repo =
                    new SnapshotRouteDefinitionRepository(loader, new RouteDefinitionConverter());

            assertEquals(List.of("v1"),
                    repo.getRouteDefinitions().collectList().block()
                            .stream().map(RouteDefinition::getId).toList());

            // 换掉来源，重载
            source.set(List.of(spec("v2", "/v2/**"), spec("v3", "/v3/**")));
            loader.reload();

            /*
             * 关键断言：这里是"推模型"——SCC 收到 RefreshRoutesEvent 后重新调本方法。
             * 如果实现里缓存了上一次的结果，热更新就不生效，路由会冻在旧配置上。
             */
            assertEquals(List.of("v2", "v3"),
                    repo.getRouteDefinitions().collectList().block()
                            .stream().map(RouteDefinition::getId).toList());
        } finally {
            loader.close();
        }
    }

    @Test
    @DisplayName("返回类型是 Flux，可以多次订阅")
    void returnsFlux() {
        Fixture f = fixture();
        try {
            Flux<RouteDefinition> flux = f.repository().getRouteDefinitions();

            // 两次订阅都应该拿到数据 —— 不能是"只能消费一次"的流
            assertEquals(1, flux.collectList().block().size());
            assertEquals(1, flux.collectList().block().size());
        } finally {
            f.loader().close();
        }
    }

    @Test
    @DisplayName("save 是空实现但显式完成 —— Actuator 调它不能报错")
    void saveCompletesWithoutError() {
        Fixture f = fixture();
        try {
            Mono<Void> result = f.repository().save(Mono.just(new RouteDefinition()));
            assertDoesNotThrow(() -> result.block());
        } finally {
            f.loader().close();
        }
    }

    @Test
    @DisplayName("delete 同样空实现 —— 不抛异常")
    void deleteCompletesWithoutError() {
        Fixture f = fixture();
        try {
            assertDoesNotThrow(() -> f.repository().delete(Mono.just("whatever")).block());
        } finally {
            f.loader().close();
        }
    }

    @Test
    @DisplayName("空快照时返回空流，不是错误")
    void emptySnapshotGivesEmptyFlux() {
        MutableSource source = new MutableSource();
        source.set(List.of());

        RouteLoader loader = new RouteLoader(source);
        loader.start();

        try {
            SnapshotRouteDefinitionRepository repo =
                    new SnapshotRouteDefinitionRepository(loader, new RouteDefinitionConverter());

            List<RouteDefinition> defs = repo.getRouteDefinitions().collectList().block();
            assertNotNull(defs);
            assertTrue(defs.isEmpty());
        } finally {
            loader.close();
        }
    }
}
