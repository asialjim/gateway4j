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
package com.asialjim.gateway4j.webmvc.support;

import com.asialjim.gateway4j.route.RouteSpec;

import java.net.URI;

/**
 * 构造转发目标 URI —— 含 {@code stripParts} 路径截断。
 *
 * <h2>为什么截断在这里做，而不是一个独立过滤器</h2>
 *
 * <p>{@code HandlerFilterFunction} 拿到的是 {@code ServerRequest}，改 URL 需要重建整个对象。
 * 每加一层过滤器就多一次重建——而截断本来就是"最终构造代理请求"的一部分，
 * 没必要单独一层。
 *
 * <p>顺带的好处：{@code traceFilter} 记录的还是原始路径，这里才截断，
 * 排查时能同时看到"原始路径"和"转发路径"。
 *
 * <h2>截断语义</h2>
 *
 * <pre>
 *   path = /api/user/123/detail, stripParts = 2
 *   → 去掉前 2 段  →  /123/detail
 *   → service = lb://user-service
 *   → 目标   = lb://user-service/123/detail
 *
 *   注意：只截断路径段，不动 query string。
 * </pre>
 *
 * @author Asial Jim
 */
public final class TargetUriBuilder {

    private TargetUriBuilder() {
    }

    /**
     * 拼接转发目标。
     *
     * @param spec      路由声明
     * @param rawPath   请求的原始路径（不含 query）
     * @param query     原始 query string，可为 {@code null}
     * @return 目标 URI
     */
    public static URI build(RouteSpec spec, String rawPath, String query) {
        String remaining = stripPrefix(rawPath, spec.stripParts());

        StringBuilder sb = new StringBuilder(spec.resolvedService());
        if (!remaining.isEmpty()) {
            if (!remaining.startsWith("/"))
                sb.append('/');
            sb.append(remaining);
        }
        if (query != null && !query.isEmpty())
            sb.append('?').append(query);

        return URI.create(sb.toString());
    }

    /**
     * 去掉路径的前 N 段。
     *
     * <pre>
     *   stripPrefix("/api/user/123", 2)  →  "/123"
     *   stripPrefix("/api/user/123", 0)  →  "/api/user/123"
     *   stripPrefix("/api", 5)           →  ""      截断超出实际段数时返回空串
     * </pre>
     *
     * @param path  原始路径
     * @param parts 要截断的段数
     * @return 剩余路径，以 {@code /} 开头；截完为空时返回空串
     */
    public static String stripPrefix(String path, int parts) {
        if (path == null || path.isEmpty() || parts <= 0)
            return path == null ? "" : path;

        int index = 0;
        int stripped = 0;

        while (stripped < parts && index < path.length()) {
            int next = path.indexOf('/', index + 1);
            if (next < 0) {
                // 最后一段：截断完就没了
                return "";
            }
            index = next;
            stripped++;
        }

        return path.substring(index);
    }
}
