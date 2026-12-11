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

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link Principal} 与 {@link IdentityInjector#eraseOnly} 的语义。
 */
class PrincipalTest {

    @Test
    @DisplayName("有 userid 时用它作为主体")
    void useridTakesPrecedence() {
        Principal p = new Principal("10086", "sess-1", "wechat", "openid-abc", Map.of());
        assertEquals("10086", p.effectiveSubject());
        assertFalse(p.isAnonymous());
    }

    @Test
    @DisplayName("纯渠道用户回退到 channelUserid")
    void fallsBackToChannelUserid() {
        Principal p = new Principal(null, "sess-1", "wechat", "openid-abc", Map.of());
        assertEquals("openid-abc", p.effectiveSubject());
        assertFalse(p.isAnonymous());
    }

    @Test
    @DisplayName("两者都空时为匿名")
    void anonymousWhenNoSubject() {
        assertTrue(new Principal(null, "sess-1", null, null, Map.of()).isAnonymous());
        assertTrue(new Principal("  ", "sess-1", null, null, Map.of()).isAnonymous());
    }

    @Test
    @DisplayName("attributes 为 null 时归一成空 Map")
    void nullAttributesBecomeEmpty() {
        Principal p = new Principal("u", "s", null, null, null);
        assertNotNull(p.attributes());
        assertTrue(p.attributes().isEmpty());
    }

    @Test
    @DisplayName("attributes 是防御性拷贝")
    void attributesImmutable() {
        Map<String, String> mutable = new LinkedHashMap<>();
        mutable.put("k", "v");

        Principal p = new Principal("u", "s", null, null, mutable);
        mutable.put("k2", "v2");

        assertEquals(1, p.attributes().size(), "外部改动不该影响 Principal");
        assertThrows(UnsupportedOperationException.class,
                () -> p.attributes().put("x", "y"));
    }

    @Test
    @DisplayName("eraseOnly 只产生 null 值（表示删除头）")
    void eraseOnlyProducesNullValues() {
        IdentityInjector injector = IdentityInjector.eraseOnly(
                java.util.List.of("x-user-id", "x-session-id"));

        Map<String, String> headers = injector.inject(Principal.of("u", "s"), Credential.ofToken("t"));

        assertEquals(2, headers.size());
        assertTrue(headers.keySet().contains("x-user-id"));
        assertNull(headers.get("x-user-id"), "null 值语义是删除该头");
        assertNull(headers.get("x-session-id"));
    }
}
