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
 * 一条路由的<b>凭证来源</b>。
 *
 * <h2>为什么按路由配，而不是全局配</h2>
 *
 * <p>同一个网关同时服务多种客户端，各自的凭证习惯天然不同：
 *
 * <pre>
 *   /api/admin/**   后台管理系统  Cookie: X-SESSION-ID + X-CSRF-TOKEN
 *                                （浏览器自动带，CSRF 必须走 Cookie+头双提交）
 *
 *   /api/rest/**    对外开放 API  Authorization: Bearer xxx
 *                                （REST 惯例，curl / Postman 直接调）
 *
 *   /api/app/**     移动端        x-user-token: xxx
 *                                （App 自己管 Cookie，只用头）
 * </pre>
 *
 * <p>全局配一项意味着上面三种只能有一种成立，剩下两种要么改前端、
 * 要么在网关前面再挂一层适配——两者都是在正确的地方做错误的事。
 *
 * <h2>源与汇是两回事</h2>
 *
 * <p>这里配的是<b>从哪里读</b>。读出来验证通过后，<b>往哪里写</b>是全局统一的
 * （{@code web4j.identity.*}）——下游服务只认一套头。
 *
 * <p>这正是网关存在的意义：把"多种客户端"的差异挡在外面，让下游只面对一种形态。
 *
 * @param type     从哪读：Cookie / 请求头 / Authorization Bearer
 * @param tokenKey 凭证的键名
 * @param csrfKey  CSRF 的键名，可为 {@code null}（不需要 CSRF 的场景）
 * @author Asial Jim
 */
public record CredentialSource(Type type, String tokenKey, String csrfKey) {

    public CredentialSource {
        Objects.requireNonNull(type, "type 不能为空");

        if ((type == Type.HEADER || type == Type.COOKIE)
                && (tokenKey == null || tokenKey.isBlank()))
            throw new IllegalArgumentException(type + " 方式必须指定 tokenKey，实际：" + tokenKey);
    }

    /**
     * 凭证的读取位置。
     */
    public enum Type {

        /**
         * 从 Cookie 读。
         *
         * <p>浏览器会自动带上，前端不用写代码——但这也意味着 CSRF 攻击面存在，
         * 所以这类路由通常必须同时校验 {@code csrfKey}。
         */
        COOKIE,

        /**
         * 从普通请求头读。
         *
         * <p>App / 服务端调用的常见形态。头不会自动携带，CSRF 风险低。
         */
        HEADER,

        /**
         * 从 {@code Authorization: Bearer <token>} 读。
         *
         * <p>REST 惯例。{@code tokenKey} 被忽略——位置固定是 {@code Authorization}。
         */
        BEARER
    }

    /**
     * 默认来源：{@code x-web4j-token} 请求头。
     *
     * <p>与 {@code web4j} 的默认值一致。路由不配 {@code credential} 时用这个。
     */
    public static CredentialSource defaults() {
        return new CredentialSource(Type.HEADER, "x-web4j-token", "x-web4j-csrf");
    }

    /** Cookie 来源 */
    public static CredentialSource cookie(String tokenKey, String csrfKey) {
        return new CredentialSource(Type.COOKIE, tokenKey, csrfKey);
    }

    /** 请求头来源 */
    public static CredentialSource header(String tokenKey, String csrfKey) {
        return new CredentialSource(Type.HEADER, tokenKey, csrfKey);
    }

    /** Authorization Bearer 来源 */
    public static CredentialSource bearer() {
        return new CredentialSource(Type.BEARER, "Authorization", null);
    }

    /** 是否需要校验 CSRF —— Cookie 方式下这是硬要求 */
    public boolean requiresCsrf() {
        return this.csrfKey != null && !this.csrfKey.isBlank();
    }
}
