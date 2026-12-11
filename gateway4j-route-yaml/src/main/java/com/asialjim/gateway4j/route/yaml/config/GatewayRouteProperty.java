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
package com.asialjim.gateway4j.route.yaml.config;

import com.asialjim.gateway4j.route.CredentialSource;
import com.asialjim.gateway4j.route.RouteSpec;
import lombok.Data;

/**
 * YAML 里的一条路由 —— 可变的绑定模型。
 *
 * <p>{@link RouteSpec} 是 record，Spring 的 {@code @ConfigurationProperties} 绑不了
 * （record 只能通过构造器绑定，且需要额外的注解配置）。所以用这个中间类接配置，
 * {@link #toSpec()} 转成不可变的 {@code RouteSpec}。
 *
 * <p>转换时 {@code RouteSpec} 的构造器会做全部校验——配置写错了会在启动期就报错，
 * 而不是等到第一个请求 404。
 *
 * @author Asial Jim
 */
@Data
public class GatewayRouteProperty {

    /** 唯一标识，也是下游路由的 id */
    private String name;

    /** 完整路径模式，如 {@code /api/user/**} */
    private String path;

    /** 转发目标，不含协议时按服务发现处理 */
    private String service;

    /** 截断的路径段数 */
    private int stripParts = 0;

    /** 是否认证 */
    private boolean auth = false;

    /** 是否解密请求体 */
    private boolean requestDecrypt = false;

    /** 是否加密响应体 */
    private boolean responseEncrypt = false;

    /** 转发失败是否有兜底 */
    private boolean fallback = false;

    /** 匹配优先级，小的先匹配 */
    private int order = 0;

    /** 备注 */
    private String desc = "";

    /**
     * 转成不可变路由。
     *
     * @return 路由声明
     * @throws IllegalArgumentException 配置非法（由 {@link RouteSpec} 的构造器抛出）
     */
    /**
     * 这条路由从哪读凭证。
     *
     * <p>不配时用默认的 {@code x-web4j-token} 请求头。
     */
    private Credential credential;

    /**
     * 路由级凭证来源。
     *
     * <p>字段是可变 POJO（Spring 的 Binder 需要 setter），{@link #toSource()}
     * 转成不可变的 {@link CredentialSource}。
     */
    @Data
    public static class Credential {

        /**
         * {@code COOKIE} / {@code HEADER} / {@code BEARER}。
         */
        private String type;

        private String tokenKey;

        private String csrfKey;

        public CredentialSource toSource() {
            if (this.type == null || this.type.isBlank())
                return CredentialSource.defaults();

            CredentialSource.Type t;
            try {
                t = CredentialSource.Type.valueOf(this.type.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                /*
                 * 配了不认识的值 —— 直接抛，不要静默退回默认。
                 *
                 * 凭证来源配错是安全问题：用户以为 /api/admin/** 在验 Cookie，
                 * 实际退化成了别的，不会有人发现。
                 */
                throw new IllegalArgumentException(
                        "未知的 credential.type: " + this.type + "（可选 COOKIE / HEADER / BEARER）");
            }

            return new CredentialSource(t, this.tokenKey, this.csrfKey);
        }
    }

    public RouteSpec toSpec() {
        return new RouteSpec(
                this.name, this.path, this.service,
                this.stripParts, this.auth, this.requestDecrypt, this.responseEncrypt,
                this.fallback, this.order, this.desc,
                this.credential == null ? CredentialSource.defaults() : this.credential.toSource());
    }
}
