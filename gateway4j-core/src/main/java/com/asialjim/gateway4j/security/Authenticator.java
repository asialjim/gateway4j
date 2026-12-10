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

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 凭证 → 主体。网关不关心你用什么令牌体系。
 *
 * <p><b>同步接口。</b> 两套栈都用它，但调用方式不同：
 * <ul>
 *   <li><b>WebMVC + 虚拟线程</b>：直接调用。阻塞查询会自动 unmount 载体线程，
 *       不需要包 {@code supplyAsync}</li>
 *   <li><b>WebFlux</b>：<b>不要在 event loop 上直接调</b>——用 {@link #async} 包一层，
 *       切到 {@code Schedulers.boundedElastic()}</li>
 * </ul>
 *
 * <h2>实现必须遵守的两条</h2>
 *
 * <p><b>① 验签在前，查介质在后。</b> 伪造的凭证不该消耗一次 Redis / 数据库查询：
 * <pre>{@code
 * public Optional<Principal> authenticate(Credential c) {
 *     if (!verifySignature(c.token()))     // 纯计算，微秒级
 *         return Optional.empty();         // 伪造的令牌，Redis 一次都不碰
 *     return loadSession(c.token());       // 验过了才查
 * }
 * }</pre>
 * 网关是高 QPS 位置。顺序反了，攻击者每秒十万个伪造令牌就能打满 Redis 连接池。
 *
 * <p><b>② 返回 {@link Optional#empty()} 而不是抛异常</b>表示"认证失败"。
 * 未登录、会话过期、令牌无效都是正常状态，不是错误——交给授权环节决定
 * 是放行（公开接口）还是拒绝（受保护接口）。真正的系统故障（Redis 不可达）
 * 才抛异常。
 *
 * @author Asial Jim
 */
@FunctionalInterface
public interface Authenticator {

    /**
     * 验证凭证并加载主体。
     *
     * @param credential 从请求提取出的凭证
     * @return 认证通过的主体；{@link Optional#empty()} 表示认证失败（凭证无效 / 会话过期）
     */
    Optional<Principal> authenticate(Credential credential);

    /**
     * 供 WebFlux 适配层使用：把同步实现包成异步，切到指定 executor。
     *
     * <p>WebFlux 栈下阻塞 event loop 会拖垮整台网关，所以必须切线程。
     * 适配层默认传 {@code Schedulers.boundedElastic()}。
     *
     * <p><b>不要用默认的 {@code ForkJoinPool.commonPool()}</b>——高 QPS 下打满它会影响
     * JDK 内部所有使用 commonPool 的地方（包括 parallelStream）。
     *
     * @param delegate  同步实现
     * @param credential 凭证
     * @param executor  执行阻塞调用的线程池
     * @return 异步结果
     */
    static CompletableFuture<Optional<Principal>> async(
            Authenticator delegate, Credential credential, Executor executor) {
        return CompletableFuture.supplyAsync(() -> delegate.authenticate(credential), executor);
    }
}
