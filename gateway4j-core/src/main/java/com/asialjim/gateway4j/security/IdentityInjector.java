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
 * 主体 → 注入下游的可信身份头。
 *
 * <h2>硬约束：先删再写</h2>
 *
 * <p>实现<b>必须</b>先抹掉客户端可能伪造的身份头，再写入网关签过名的那份。
 * 这不是优化，是安全前提。
 *
 * <p>不抹掉的后果：
 * <pre>
 *   客户端 → 网关（auth=false 的公开路由，网关按设计不注入身份）
 *          → 下游服务读 x-user-id = 999（客户端自己伪造的）
 *          → 下游以为是网关认证过的身份
 * </pre>
 *
 * <p><b>匿名路由也要抹。</b> 这是最容易漏的地方——"这条路由不需要认证，那我什么都不用做"
 * 是错的。下游看到身份头，就一定是网关写的。
 *
 * <h2>返回值的语义</h2>
 *
 * <p>{@code Map<String, String>}，其中：
 * <ul>
 *   <li>{@code value != null} → 设置该头</li>
 *   <li>{@code value == null} → <b>删除该头</b></li>
 * </ul>
 *
 * <p>用返回 Map 而不是直接改请求，是为了让 {@code core} 不依赖任何框架的请求类型。
 * 两套适配层的过滤器会把 Map 应用到各自的请求对象上，并按插入顺序保证"先删后写"。
 *
 * @author Asial Jim
 */
@FunctionalInterface
public interface IdentityInjector {

    /**
     * 计算要注入下游的身份头。
     *
     * @param principal  已认证的主体
     * @param credential 认证用的原始凭证
     * @return 头名 → 值；值为 {@code null} 表示删除该头
     */
    Map<String, String> inject(Principal principal, Credential credential);

    /**
     * 匿名请求（{@code auth: false} 的路由）用的注入器：只删不写。
     *
     * <p>适配层的 {@code annoFilter} 可以直接用它。
     *
     * @param identityHeaders 需要抹掉的身份头名
     * @return 全部为 {@code null} 值的 Map
     */
    static IdentityInjector eraseOnly(Iterable<String> identityHeaders) {
        return (principal, credential) -> {
            Map<String, String> result = new java.util.LinkedHashMap<>();
            for (String h : identityHeaders)
                result.put(h, null);
            return result;
        };
    }
}
