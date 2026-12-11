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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link CredentialSource} 的构造期校验与默认值。
 *
 * @author Asial Jim
 */
class CredentialSourceTest {

    @Test
    @DisplayName("默认来源是 x-web4j-token 请求头")
    void defaults() {
        CredentialSource s = CredentialSource.defaults();

        assertEquals(CredentialSource.Type.HEADER, s.type());
        assertEquals("x-web4j-token", s.tokenKey());
        assertEquals("x-web4j-csrf", s.csrfKey());
    }

    @Test
    @DisplayName("COOKIE / HEADER 必须给 tokenKey —— 缺了就是配置错误")
    void requiresTokenKeyForCookieAndHeader() {
        assertThrows(IllegalArgumentException.class,
                () -> new CredentialSource(CredentialSource.Type.COOKIE, null, null));

        assertThrows(IllegalArgumentException.class,
                () -> new CredentialSource(CredentialSource.Type.HEADER, "  ", null));

        // BEARER 位置固定，不需要 tokenKey
        assertDoesNotThrow(() -> new CredentialSource(CredentialSource.Type.BEARER, null, null));
    }

    @Test
    @DisplayName("三个便利工厂")
    void factories() {
        assertEquals(CredentialSource.Type.COOKIE,
                CredentialSource.cookie("X-SESSION-ID", "X-CSRF-TOKEN").type());
        assertEquals(CredentialSource.Type.HEADER,
                CredentialSource.header("x-user-token", null).type());
        assertEquals(CredentialSource.Type.BEARER, CredentialSource.bearer().type());
    }

    @Test
    @DisplayName("requiresCsrf 只有配了 csrfKey 才为真")
    void requiresCsrf() {
        assertTrue(CredentialSource.cookie("t", "c").requiresCsrf());
        assertFalse(CredentialSource.bearer().requiresCsrf());
        assertFalse(CredentialSource.header("t", null).requiresCsrf());
        assertFalse(CredentialSource.header("t", "  ").requiresCsrf());
    }

    @Test
    @DisplayName("RouteSpec 不指定凭证来源时用默认值")
    void routeSpecFallsBackToDefaults() {
        RouteSpec spec = new RouteSpec("a", "/a/**", "http://svc",
                0, true, false, false, false, 0, null);

        assertEquals(CredentialSource.Type.HEADER, spec.credential().type());
        assertEquals("x-web4j-token", spec.credential().tokenKey());
    }

    @Test
    @DisplayName("RouteSpec 显式传 null 也不炸")
    void routeSpecToleratesNullCredential() {
        RouteSpec spec = new RouteSpec("a", "/a/**", "http://svc",
                0, true, false, false, false, 0, null, null);

        assertNotNull(spec.credential());
    }

    @Test
    @DisplayName("RouteSpec 携带自定义来源")
    void routeSpecCarriesCustomSource() {
        RouteSpec spec = new RouteSpec("a", "/api/admin/**", "http://svc",
                0, true, false, false, false, 0, null,
                CredentialSource.cookie("X-SESSION-ID", "X-CSRF-TOKEN"));

        assertEquals(CredentialSource.Type.COOKIE, spec.credential().type());
        assertEquals("X-SESSION-ID", spec.credential().tokenKey());
    }
}
