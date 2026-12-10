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
package com.asialjim.gateway4j.security;

import java.util.Map;

/**
 * 从请求里提取出的凭证 —— 原样交给 {@link Authenticator}，网关不解读它的含义。
 *
 * <p>可能是 Bearer token、Cookie 里的会话 ID、AK/SK 签名、甚至是双向证书的指纹。
 * {@code gateway4j} 只负责"从请求里取出来"，怎么验是你的事。
 *
 * @param token  主凭证。对 Bearer / 会话令牌来说就是令牌本身
 * @param csrf   附带凭证（如 CSRF 令牌），没有时为 {@code null}
 * @param headers 原始请求头，某些认证方案（AK/SK 签名）需要读多个头
 * @author Asial Jim
 */
public record Credential(
        String token,
        String csrf,
        Map<String, String> headers
) {

    public Credential {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public static Credential ofToken(String token) {
        return new Credential(token, null, Map.of());
    }

    public static Credential ofToken(String token, String csrf) {
        return new Credential(token, csrf, Map.of());
    }

    public boolean hasToken() {
        return this.token != null && !this.token.isBlank();
    }

    /** 读一个请求头，不存在时返回 {@code null} */
    public String header(String name) {
        return this.headers.get(name);
    }
}
