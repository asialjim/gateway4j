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

import java.util.Objects;

/**
 * 一条路由的声明。
 *
 * <p><b>不可变。</b> 改了就该构造一个新实例，由 {@link RouteLoader} 原子替换整个快照——
 * 而不是原地改字段（那样并发读会看到中间状态）。
 *
 * <p><b>构造期校验。</b> 非法路由根本创建不出来，所以 {@code RouteLoader} 不需要
 * "跳过坏路由"的逻辑：坏路由在进入集合之前就已经失败了。
 *
 * <h2>为什么没有 {@code fallback} 字段</h2>
 *
 * <p>早期版本有一个 {@code boolean fallback}，注释写"转发失败时是否有兜底响应"，
 * 但<b>没有任何代码读它</b>——配了完全没效果，属于静默失败。
 *
 * <p>兜底路由用现有能力就能表达，不需要专门的开关：
 *
 * <pre>
 *   - name: fallback-404
 *     path: /**                  # 匹配一切
 *     service: fallback-service
 *     order: 9999                # 排在所有业务路由之后
 * </pre>
 *
 * <p>删掉一个"声明了但不生效"的字段，比留着一个永远为 {@code false} 的开关诚实。
 *
 * @param name             唯一标识，也是下游 {@code RouteDefinition} / {@code RouterFunction} 的 id
 * @param path             完整路径模式，必须 {@code /} 开头。支持 {@code *} / {@code **} / {@code {var}}
 * @param service          转发目标。不含 {@code ://} 时按服务发现处理（补 {@code lb://}）
 * @param stripParts       转发前截断的路径段数。{@code /api/user/123} + {@code 2} → {@code /123}
 * @param auth             是否认证
 * @param requestDecrypt   是否解密请求体
 * @param responseEncrypt  是否加密响应体
 * @param order            匹配优先级，小的先匹配
 * @param desc             备注，只用于日志
 * @author Asial Jim
 */
public record RouteSpec(
        String name,
        String path,
        String service,
        int stripParts,
        boolean auth,
        boolean requestDecrypt,
        boolean responseEncrypt,
        int order,
        String desc,
        CredentialSource credential
) {

    /**
     * 兼容构造器：不指定凭证来源时用默认值。
     *
     * <p>绝大多数路由用默认的 {@code x-web4j-token} 头就够了，
     * 让它们每次都得写第 11 个参数只是噪音。
     */
    public RouteSpec(String name, String path, String service, int stripParts,
                     boolean auth, boolean requestDecrypt, boolean responseEncrypt,
                     int order, String desc) {
        this(name, path, service, stripParts, auth, requestDecrypt, responseEncrypt,
                order, desc, CredentialSource.defaults());
    }

    public RouteSpec {
        Objects.requireNonNull(name, "name 不能为空");
        Objects.requireNonNull(path, "path 不能为空");
        Objects.requireNonNull(service, "service 不能为空");

        if (name.isBlank())
            throw new IllegalArgumentException("name 不能为空白");
        if (!path.startsWith("/"))
            throw new IllegalArgumentException("path 必须以 / 开头: " + path);
        if (service.isBlank())
            throw new IllegalArgumentException("service 不能为空白: " + name);
        if (stripParts < 0)
            throw new IllegalArgumentException("stripParts 不能为负: " + stripParts);

        desc = desc == null ? "" : desc;
        credential = credential == null ? CredentialSource.defaults() : credential;
    }

    /**
     * 补齐转发目标：不含协议时按服务发现处理。
     *
     * @return {@code lb://user-service} 这样的完整 URI 字符串
     */
    public String resolvedService() {
        return service.contains("://") ? service : "lb://" + service;
    }

    /**
     * 构造器便捷入口——只关心必填三项时用。
     */
    public static RouteSpec of(String name, String path, String service) {
        return new RouteSpec(name, path, service, 0, false, false, false, 0, "");
    }
}
