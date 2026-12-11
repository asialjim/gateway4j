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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 默认身份注入器的行为测试。
 *
 * <p>最要紧的一条：<b>凭证的值必须原样传递</b>。网关是门，不是发证机关。
 *
 * @author Asial Jim
 */
class CredentialForwardingInjectorTest {

    private static final Set<String> ALL_HEADERS = new LinkedHashSet<>(List.of(
            "x-user-token", "x-user-csrf", "x-user-id", "x-session-id",
            "x-timestamp", "x-nonce", "x-sign"));

    private static CredentialForwardingInjector injector() {
        return new CredentialForwardingInjector(
                "x-user-token", "x-user-csrf", "x-user-id", "x-session-id", ALL_HEADERS);
    }

    private static Principal principal() {
        return Principal.of("10086", "sess-abc");
    }

    @Test
    @DisplayName("凭证值原样搬运 —— 网关不改写、不重签")
    void forwardsCredentialVerbatim() {
        Credential credential = Credential.ofToken("raw-token-value", "raw-csrf-value");

        Map<String, String> headers = injector().inject(principal(), credential);

        assertEquals("raw-token-value", headers.get("x-user-token"));
        assertEquals("raw-csrf-value", headers.get("x-user-csrf"));
    }

    @Test
    @DisplayName("主体标识来自 Principal")
    void writesSubjectFromPrincipal() {
        Map<String, String> headers = injector().inject(
                principal(), Credential.ofToken("t", "c"));

        assertEquals("10086", headers.get("x-user-id"));
        assertEquals("sess-abc", headers.get("x-session-id"));
    }

    @Test
    @DisplayName("纯渠道用户（无 userid）回退到渠道标识")
    void fallsBackToChannelUserid() {
        Principal channelOnly = new Principal(null, "sess-1", "wx", "openid-xyz", Map.of());

        Map<String, String> headers = injector().inject(channelOnly, Credential.ofToken("t"));
        assertEquals("openid-xyz", headers.get("x-user-id"));
    }

    @Test
    @DisplayName("全部身份头都先置 null —— 客户端的伪造值必须先清掉")
    void erasesAllIdentityHeadersFirst() {
        Map<String, String> headers = injector().inject(
                principal(), Credential.ofToken("t", "c"));

        /*
         * 关键：Map 里必须包含每一个身份头。
         * 缺一个，客户端在请求里伪造的那一个就会原样透到下游。
         */
        for (String name : ALL_HEADERS)
            assertTrue(headers.containsKey(name), "缺少头：" + name);
    }

    @Test
    @DisplayName("没带凭证时不写 token 头，但仍然删")
    void noTokenWhenCredentialMissing() {
        Map<String, String> headers = injector().inject(principal(), Credential.ofToken(null));

        // 没有值可写，但删除动作还在（值仍是 null）
        assertNull(headers.get("x-user-token"));
        assertNull(headers.get("x-user-csrf"));
        // 主体标识照写
        assertEquals("10086", headers.get("x-user-id"));
    }

    @Test
    @DisplayName("credential 为 null 也不炸")
    void toleratesNullCredential() {
        Map<String, String> headers = assertDoesNotThrow(
                () -> injector().inject(principal(), null));

        assertEquals("10086", headers.get("x-user-id"));
        assertNull(headers.get("x-user-token"));
    }

    @Test
    @DisplayName("下游头名可自由配置 —— 前端 Cookie 换成 Authorization")
    void headerNamesAreConfigurable() {
        CredentialForwardingInjector custom = new CredentialForwardingInjector(
                "Authorization", "x-user-csrf", "x-user-id", "x-session-id", ALL_HEADERS);

        Map<String, String> headers = custom.inject(
                principal(), Credential.ofToken("Bearer xxx", "c"));

        // 值仍旧原样，只是位置不同
        assertEquals("Bearer xxx", headers.get("Authorization"));
    }

    @Test
    @DisplayName("空的 csrf 不写 —— 避免下游收到空字符串")
    void skipsBlankCsrf() {
        Map<String, String> headers = injector().inject(
                principal(), Credential.ofToken("t", "   "));

        assertNull(headers.get("x-user-csrf"), "空白 csrf 不该写成有值");
    }
}
