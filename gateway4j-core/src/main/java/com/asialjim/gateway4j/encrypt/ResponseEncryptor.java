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
 * 响应体加密 —— <b>库不做实现</b>，由使用方提供。
 *
 * <p>设计与 {@link RequestDecryptor} 对称：算法、密钥来源、密钥轮换都是使用方的决定。
 *
 * <p>没配时同样原样透传——路由开了 {@code responseEncrypt: true} 但没有 Bean，
 * 只是不加这一层，不影响转发。
 *
 * @author Asial Jim
 */
public interface ResponseEncryptor {

    /**
     * 这个加密器管不管这种内容类型。
     *
     * @param contentType 响应的 {@code Content-Type}
     * @return 是否由本加密器处理
     */
    boolean supports(MediaTypeInfo contentType);

    /**
     * 加密响应体。
     *
     * @param body 明文响应体
     * @return 密文
     * @throws EncryptException 加密失败——网关会返回 500
     */
    byte[] encrypt(byte[] body) throws EncryptException;

    /** 加密失败 */
    class EncryptException extends RuntimeException {
        public EncryptException(String message) {
            super(message);
        }

        public EncryptException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
