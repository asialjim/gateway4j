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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link RouteLoader} 的加载语义。
 */
class RouteLoaderTest {

    private RouteLoader loader;

    @AfterEach
    void tearDown() {
        if (loader != null)
            loader.close();
    }

    /** 可控的 RouteSource：测试里手动改返回值和失败行为 */
    private static class StubSource implements RouteSource {
        volatile List<RouteSpec> routes = List.of();
        volatile boolean fail = false;
        final AtomicInteger loadCount = new AtomicInteger();

        @Override
        public List<RouteSpec> load() {
            loadCount.incrementAndGet();
            if (fail)
                throw new RouteLoadException("介质不可达");
            return routes;
        }

        @Override
        public String sourceId() {
            return "stub:test";
        }
    }

    @Test
    @DisplayName("start 同步加载一次，current 立刻有内容")
    void startLoadsSynchronously() {
        StubSource source = new StubSource();
        source.routes = List.of(RouteSpec.of("a", "/a/**", "svc-a"));

        loader = new RouteLoader(source);
        loader.start();

        assertEquals(1, loader.current().size());
        assertEquals(1, source.loadCount.get());
    }

    @Test
    @DisplayName("首次加载失败直接抛出，不留空快照")
    void startFailsFast() {
        StubSource source = new StubSource();
        source.fail = true;

        loader = new RouteLoader(source);

        assertThrows(RouteLoadException.class, loader::start);
        assertTrue(loader.current().isEmpty());
    }

    @Test
    @DisplayName("reload 失败时旧快照保持不变")
    void reloadFailureKeepsOldSnapshot() {
        StubSource source = new StubSource();
        source.routes = List.of(RouteSpec.of("a", "/a/**", "svc-a"));

        loader = new RouteLoader(source);
        loader.start();

        RouteSnapshot before = loader.current();
        assertEquals(1, before.size());

        // 介质挂掉
        source.fail = true;
        assertThrows(RouteLoadException.class, loader::reload);

        // 旧快照还在，服务不受影响
        assertSame(before, loader.current());
        assertEquals(1, loader.current().size());
    }

    @Test
    @DisplayName("校验失败（name 重复）时旧快照保持不变——全有或全无")
    void validationFailureKeepsOldSnapshot() {
        StubSource source = new StubSource();
        source.routes = List.of(RouteSpec.of("a", "/a/**", "svc-a"));

        loader = new RouteLoader(source);
        loader.start();
        RouteSnapshot before = loader.current();

        // 新配置里有重复 name
        source.routes = List.of(
                RouteSpec.of("dup", "/x/**", "svc-x"),
                RouteSpec.of("dup", "/y/**", "svc-y"));

        assertThrows(RouteLoadException.class, loader::reload);

        // 关键：没有"部分更新"——旧快照原地不动
        assertSame(before, loader.current());
        assertEquals(1, loader.current().size());
        assertEquals("a", loader.current().routes().getFirst().name());
    }

    @Test
    @DisplayName("version 单调递增")
    void versionIncrements() {
        StubSource source = new StubSource();
        source.routes = List.of(RouteSpec.of("a", "/a/**", "svc-a"));

        loader = new RouteLoader(source);
        loader.start();
        long v1 = loader.current().version();

        source.routes = List.of(
                RouteSpec.of("a", "/a/**", "svc-a"),
                RouteSpec.of("b", "/b/**", "svc-b"));
        loader.reload();
        long v2 = loader.current().version();

        assertTrue(v2 > v1, "第二次加载的 version 应该更大");
        assertEquals(2, loader.current().size());
    }

    @Test
    @DisplayName("内容没变时不通知监听器")
    void noNotifyWhenUnchanged() {
        StubSource source = new StubSource();
        source.routes = List.of(RouteSpec.of("a", "/a/**", "svc-a"));

        loader = new RouteLoader(source);
        loader.start();

        List<RouteSnapshot> notified = new CopyOnWriteArrayList<>();
        loader.addListener(notified::add);

        // 同样的内容再加载一次
        loader.reload();

        assertTrue(notified.isEmpty(), "内容一致不该触发通知");
    }

    @Test
    @DisplayName("内容变化时通知监听器，且拿到的是新快照")
    void notifyOnChange() {
        StubSource source = new StubSource();
        source.routes = List.of(RouteSpec.of("a", "/a/**", "svc-a"));

        loader = new RouteLoader(source);
        loader.start();

        List<RouteSnapshot> notified = new CopyOnWriteArrayList<>();
        loader.addListener(notified::add);

        source.routes = List.of(
                RouteSpec.of("a", "/a/**", "svc-a"),
                RouteSpec.of("b", "/b/**", "svc-b"));
        loader.reload();

        assertEquals(1, notified.size());
        assertSame(loader.current(), notified.getFirst());
        assertEquals(2, notified.getFirst().size());
    }

    @Test
    @DisplayName("match 按顺序返回第一条命中的路由")
    void matchReturnsFirstHit() {
        StubSource source = new StubSource();
        source.routes = List.of(
                RouteSpec.of("specific", "/api/user/**", "svc-user"),
                RouteSpec.of("catchall", "/**", "svc-fallback"));

        loader = new RouteLoader(source);
        loader.start();

        assertEquals("specific",
                loader.current().match("/api/user/123").orElseThrow().name());
        assertEquals("catchall",
                loader.current().match("/other").orElseThrow().name());
        assertTrue(loader.current().match(null).isEmpty());
    }

    @Test
    @DisplayName("load 返回 null 视为非法")
    void nullRoutesRejected() {
        RouteSource source = new RouteSource() {
            @Override
            public List<RouteSpec> load() {
                return null;
            }

            @Override
            public String sourceId() {
                return "stub:null";
            }
        };

        loader = new RouteLoader(source);
        assertThrows(RouteLoadException.class, loader::start);
    }
}
