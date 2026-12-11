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
package com.asialjim.gateway4j.error;

import com.asialjim.standard4j.exception.ResCode;

/**
 * 网关自身的错误码。
 *
 * <p>路由配置相关的错误用 5xx：那是"网关这边配错了"，不是调用方的问题。
 * 认证/授权相关的错误由 {@code Authenticator} 的实现方自己定义（通常用
 * {@code web4j} 的 {@code SessionErrorCode}），不在这里重复。
 */
public enum GatewayErrorCode implements ResCode {

    /** 路由源加载失败：介质不可达、返回格式非法 */
    ROUTE_LOAD_FAILED("GW.ROUTE.LOAD.FAILED", "路由加载失败，服务暂时不可用", 503),

    /** 单条路由非法 */
    ROUTE_INVALID("GW.ROUTE.INVALID", "路由配置非法", 500),

    /** 一批路由里有重复的 name */
    ROUTE_DUPLICATED("GW.ROUTE.DUPLICATED", "路由名重复", 500),

    /** 路由表为空——很可能是配置错了，不是"故意没配" */
    ROUTE_EMPTY("GW.ROUTE.EMPTY", "路由表为空", 503),

    /** 请求路径没有匹配的路由 —— 404 */
    ROUTE_NOT_FOUND("GW.ROUTE.NOT.FOUND", "没有匹配的路由", 404),

    /** 同一个应用里引入了多个 RouteSource（介质 starter 互斥） */
    ROUTE_SOURCE_CONFLICT("GW.ROUTE.SOURCE.CONFLICT", "存在多个路由来源，只能引一个介质 starter", 500),

    /** 同一个应用里同时引入了 WebMVC 和 WebFlux 的 Gateway starter */
    STACK_CONFLICT("GW.STACK.CONFLICT", "同时存在 WebMVC 和 WebFlux 的 Gateway 依赖", 500),

    /** 请求体解密失败 */
    DECRYPT_FAILED("GW.ENCRYPT.DECRYPT.FAILED", "请求体解密失败", 400),

    /** 响应体加密失败 */
    ENCRYPT_FAILED("GW.ENCRYPT.ENCRYPT.FAILED", "响应体加密失败", 500);

    private final String code;
    private final String label;
    private final int status;

    GatewayErrorCode(String code, String label, int status) {
        this.code = code;
        this.label = label;
        this.status = status;
    }

    @Override
    public String getCode() {
        return this.code;
    }

    @Override
    public String getLabel() {
        return this.label;
    }

    @Override
    public int getStatus() {
        return this.status;
    }
}
