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
import java.util.Objects;

/**
 * 认证通过后的主体 —— 网关自己的最小模型，不是 Spring Security 的 {@code Authentication}。
 *
 * <p>字段设计对齐 {@code web4j} 的 {@code Web4jSession}：{@code userid} 是系统自己的用户标识，
 * {@code channel*} 是第三方渠道（微信 / 支付宝 / 抖音 / 自建）的标识。
 *
 * <p>{@link IdentityInjector} 把这里的内容签上名注入到下游请求头——下游只信任网关签过的那份。
 *
 * @param userid        系统用户 ID，可能为 {@code null}（纯渠道用户未绑定）
 * @param sessionId     会话标识
 * @param channelType   渠道类型：{@code wechat} / {@code alipay} / {@code tiktok} / {@code custom} / {@code null}
 * @param channelUserid 渠道侧的用户标识（微信 {@code openid}、支付宝 {@code user_id} 等）
 * @param attributes    扩展字段，注入时按需挑用
 * @author Asial Jim
 */
public record Principal(
        String userid,
        String sessionId,
        String channelType,
        String channelUserid,
        Map<String, String> attributes
) {

    public Principal {
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    public static Principal of(String userid, String sessionId) {
        return new Principal(userid, sessionId, null, null, Map.of());
    }

    /**
     * 注入下游时用哪个标识。
     *
     * <p>用户编号优先；纯渠道用户（未绑定系统账号）回退到渠道标识——
     * 保证下游始终能拿到一个稳定的主体。
     *
     * @return 非空标识
     */
    public String effectiveSubject() {
        if (Objects.nonNull(this.userid) && !this.userid.isBlank())
            return this.userid;
        return this.channelUserid;
    }

    public boolean isAnonymous() {
        return this.effectiveSubject() == null;
    }
}
