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
package com.asialjim.gateway4j.encrypt;

/**
 * 请求体解密 —— <b>库不做实现</b>，由使用方提供。
 *
 * <h2>为什么不做实现</h2>
 *
 * <ul>
 *   <li><b>算法是合规决策</b>：金融行业可能要求国密 SM4，内置 AES 用不上</li>
 *   <li><b>密钥来源是部署决策</b>：KMS / Vault / 环境变量 / 硬件模块</li>
 *   <li><b>密钥轮换需要版本协商</b>：新老密钥并存期间要能解两种</li>
 *   <li><b>已有的加密库不必重写</b>：{@code sensitive4j} 已经做了，写个适配器就行</li>
 * </ul>
 *
 * <h2>没配时的行为</h2>
 *
 * <p>路由开了 {@code requestDecrypt: true} 但容器里没有 {@code RequestDecryptor} Bean：
 * <b>原样透传 + WARN 日志</b>，不报错。
 *
 * <p>理由：一个配置遗漏（漏引依赖、漏注册 Bean）不该让整条业务线瘫痪。
 * 降级后业务侧会看到"我期望明文，收到密文"，错误信息直指问题；比网关 500 好排查。
 *
 * @author Asial Jim
 */
public interface RequestDecryptor {

    /**
     * 这个解密器管不管这种内容类型。
     *
     * <p>网关会遍历所有 {@code RequestDecryptor} Bean，用第一个 {@code supports()}
     * 返回 {@code true} 的解密。都不支持就原样透传。
     *
     * @param contentType 请求的 {@code Content-Type}
     * @return 是否由本解密器处理
     */
    boolean supports(MediaTypeInfo contentType);

    /**
     * 解密请求体。
     *
     * @param body 原始请求体（密文）
     * @return 解密后的明文
     * @throws DecryptException 解密失败——网关会返回 400
     */
    byte[] decrypt(byte[] body) throws DecryptException;

    /** 解密失败 */
    class DecryptException extends RuntimeException {
        public DecryptException(String message) {
            super(message);
        }

        public DecryptException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
