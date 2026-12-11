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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link JdbcCache4jRouteSource} 的缓存行为。
 *
 * <p>核心验证：<b>版本没变时不查库</b>——这是这个介质存在的全部意义。
 */
class JdbcCache4jRouteSourceTest {

    private CacheManager cacheManager;
    private CountingRepository repository;
    private JdbcCache4jRouteSource source;

    /** 记录查库次数，用来断言"缓存命中" */
    private static final class CountingRepository implements GatewayRouteRepository {
        final AtomicInteger queries = new AtomicInteger();
        volatile List<RouteSpec> routes = List.of(
                RouteSpec.of("a", "/a/**", "svc-a"),
                RouteSpec.of("b", "/b/**", "svc-b"));

        @Override
        public List<RouteSpec> findAllEnabled() {
            queries.incrementAndGet();
            return routes;
        }
    }

    @BeforeEach
    void setUp() {
        this.cacheManager = new ConcurrentMapCacheManager(
                JdbcCache4jRouteSource.NS_VERSION, JdbcCache4jRouteSource.NS_TABLE);
        this.repository = new CountingRepository();
        this.source = new JdbcCache4jRouteSource(this.repository, this.cacheManager);
    }

    @Test
    @DisplayName("首次加载查库一次")
    void firstLoadQueriesDatabase() {
        List<RouteSpec> routes = this.source.load();

        assertEquals(2, routes.size());
        assertEquals(1, this.repository.queries.get());
    }

    @Test
    @DisplayName("版本没变时不查库——这是这个介质的全部意义")
    void secondLoadHitsCache() {
        this.source.load();                                   // 第 1 次：查库
        List<RouteSpec> second = this.source.load();           // 第 2 次：命中缓存

        assertEquals(2, second.size());
        assertEquals(1, this.repository.queries.get(), "第二次不该查库");
    }

    @Test
    @DisplayName("连续多次加载只查一次库")
    void manyLoadsQueryOnce() {
        for (int i = 0; i < 10; i++)
            this.source.load();

        assertEquals(1, this.repository.queries.get());
    }

    @Test
    @DisplayName("evict 版本号后重新查库")
    void evictVersionTriggersReload() {
        this.source.load();
        assertEquals(1, this.repository.queries.get());

        // 模拟管理后台改路由：evict 版本号 + 路由表
        this.cacheManager.getCache(JdbcCache4jRouteSource.NS_VERSION)
                .evict(JdbcCache4jRouteSource.VERSION_KEY);
        this.cacheManager.getCache(JdbcCache4jRouteSource.NS_TABLE)
                .evict(JdbcCache4jRouteSource.TABLE_KEY);

        this.repository.routes = List.of(RouteSpec.of("c", "/c/**", "svc-c"));
        List<RouteSpec> routes = this.source.load();

        assertEquals(1, routes.size());
        assertEquals("c", routes.getFirst().name());
        assertEquals(2, this.repository.queries.get(), "evict 之后应该重新查库");
    }

    @Test
    @DisplayName("只 evict 路由表不 evict 版本号——仍会查库")
    void evictTableOnlyStillReloads() {
        this.source.load();

        this.cacheManager.getCache(JdbcCache4jRouteSource.NS_TABLE)
                .evict(JdbcCache4jRouteSource.TABLE_KEY);

        this.source.load();

        assertEquals(2, this.repository.queries.get(),
                "路由表没了就得重新查——不然读到的是空");
    }

    @Test
    @DisplayName("subscribe 返回 false —— 走轮询")
    void subscribeReturnsFalse() {
        assertFalse(this.source.subscribe(() -> { }));
    }

    @Test
    @DisplayName("sourceId 标识来源")
    void sourceId() {
        assertEquals("db:gateway_route", this.source.sourceId());
    }

    @Test
    @DisplayName("仓库抛异常时向上抛出")
    void repositoryFailurePropagates() {
        GatewayRouteRepository failing = () -> {
            throw new IllegalStateException("数据库挂了");
        };
        JdbcCache4jRouteSource broken = new JdbcCache4jRouteSource(failing, this.cacheManager);

        assertThrows(IllegalStateException.class, broken::load);
    }

    @Test
    @DisplayName("空路由列表也能正常缓存")
    void emptyRoutesCached() {
        this.repository.routes = List.of();

        assertTrue(this.source.load().isEmpty());
        assertTrue(this.source.load().isEmpty());

        assertEquals(1, this.repository.queries.get(), "空列表也该缓存，不该每次都查");
    }
}
