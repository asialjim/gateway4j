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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 默认的身份注入器：把凭证<b>原样搬到下游约定的位置</b>。
 *
 * <h2>凭证的值不变</h2>
 *
 * <p>前端可能通过 Cookie、也可能通过某个自定义头把凭证送到网关。网关验证完之后，
 * 把<b>同一个凭证值</b>放进下游读取的那个头里——<b>不重新签发、不改写、不加密</b>。
 *
 * <p>这是网关的定位决定的：网关是"门"，不是"发证机关"。重新签发意味着下游要认识
 * 网关的密钥、要有一套独立的验签逻辑，而它本来只是在读一个头。
 *
 * <h2>为什么要换位置</h2>
 *
 * <p>前端与网关的约定，和网关与下游的约定，是两份约定：
 *
 * <pre>
 *   前端 → 网关      Cookie: SESSION=xxx     （浏览器自动带，前端不写代码）
 *   网关 → 下游      Authorization: Bearer xxx（REST 惯例，curl/Postman 好调）
 * </pre>
 *
 * <p>两份约定各自合理，合并成一份一定有一边别扭。所以分开配：
 * 读哪里由 {@code web4j.session.token-key} 决定，写哪里由
 * {@code web4j.identity.token-key} 决定。
 *
 * <h2>先删再写</h2>
 *
 * <p>返回的 Map 里所有身份头先置 {@code null}（表示删除），再写新值。原因：
 * 客户端可以直接在请求里伪造 {@code x-user-id}，不先删就会和网关写的值同时存在，
 * 下游读到哪个先看实现——那是一个不该存在的可能。
 *
 * @author Asial Jim
 */
public class CredentialForwardingInjector implements IdentityInjector {

    /**
     * 手写 Logger 而不是 Lombok —— gateway4j-core 刻意不依赖任何非必要库，
     * 连 Lombok 都不引（另外几个类也是这个写法）。
     */
    private static final Logger log = LoggerFactory.getLogger(CredentialForwardingInjector.class);

    private final String tokenKey;
    private final String csrfKey;
    private final String userIdKey;
    private final String sessionIdKey;
    private final Set<String> identityHeaders;

    /**
     * @param tokenKey        向下游传凭证的头名
     * @param csrfKey         向下游传 CSRF 的头名
     * @param userIdKey       向下游传用户编号的头名
     * @param sessionIdKey    向下游传会话编号的头名
     * @param identityHeaders 需要先抹掉的全部身份头
     */
    public CredentialForwardingInjector(String tokenKey,
                                        String csrfKey,
                                        String userIdKey,
                                        String sessionIdKey,
                                        Iterable<String> identityHeaders) {
        this.tokenKey = tokenKey;
        this.csrfKey = csrfKey;
        this.userIdKey = userIdKey;
        this.sessionIdKey = sessionIdKey;

        Set<String> headers = new java.util.LinkedHashSet<>();
        identityHeaders.forEach(headers::add);
        this.identityHeaders = Set.copyOf(headers);
    }

    @Override
    public Map<String, String> inject(Principal principal, Credential credential) {
        Map<String, String> headers = new LinkedHashMap<>();

        // ① 先删 —— 客户端的伪造值必须先清掉
        for (String name : this.identityHeaders)
            headers.put(name, null);

        // ② 凭证原样搬运
        if (credential != null && credential.hasToken())
            put(headers, this.tokenKey, credential.token());

        if (credential != null && credential.csrf() != null && !credential.csrf().isBlank())
            put(headers, this.csrfKey, credential.csrf());

        // ③ 主体标识
        put(headers, this.userIdKey, principal.effectiveSubject());
        put(headers, this.sessionIdKey, principal.sessionId());

        if (log.isDebugEnabled())
            log.debug("[gateway]-身份-注入 headers={} subject={}",
                    headers.keySet(), principal.effectiveSubject());

        return headers;
    }

    private static void put(Map<String, String> target, String key, String value) {
        if (key != null && !key.isBlank() && value != null)
            target.put(key, value);
    }
}
