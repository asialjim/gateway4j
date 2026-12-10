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

import com.asialjim.standard4j.exception.SystemException;

/**
 * 路由加载失败：介质不可达、返回格式非法、校验不通过。
 *
 * <p>继承 {@link SystemException} 而不是 {@code BusinessException}——这是
 * "网关自己出了问题"，不是调用方的业务逻辑错误。
 *
 * <p>抛出这个异常时 {@code RouteLoader} 会保留旧快照，网关继续用旧路由服务。
 */
public class RouteLoadException extends SystemException {

    public RouteLoadException(String message) {
        super(GatewayErrorCode.ROUTE_LOAD_FAILED, message);
    }

    public RouteLoadException(String message, Throwable cause) {
        super(GatewayErrorCode.ROUTE_LOAD_FAILED, message, cause);
    }

    /** 介质返回的数据格式不对（YAML 解析失败、必填字段缺失等） */
    public static RouteLoadException invalid(String detail) {
        return new RouteLoadException("路由配置非法: " + detail);
    }

    /** 一批路由里有重复的 name */
    public static RouteLoadException duplicated(String name) {
        return new RouteLoadException("路由名重复: " + name);
    }
}
