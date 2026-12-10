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
package com.asialjim.gateway4j.webmvc.filter;

import com.asialjim.gateway4j.error.GatewayErrorCode;
import com.asialjim.standard4j.exception.BusinessException;
import com.asialjim.standard4j.exception.ResCode;
import com.asialjim.standard4j.result.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * 全局异常兜底 —— 把任何异常转成统一的 {@code Result} 响应。
 *
 * <p>最外层的过滤器。上游服务的异常、解密失败、认证异常都在这里收敛成一个格式。
 *
 * <p><b>不泄露内部信息</b>：堆栈只进日志，不进响应。业务异常用它自己的
 * {@link ResCode}（状态码和业务码都精确），其它异常统一 500。
 *
 * @author Asial Jim
 */
@Slf4j
public final class GlobalExceptionFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) {
        try {
            return next.handle(request);

        } catch (BusinessException e) {
            // 业务异常：状态码和业务码都来自 ResCode
            log.debug("[gateway]-异常-业务 {}", e.getMessage());
            return respond(e.getStatus(), e.resCode(), e.getMessage());

        } catch (Throwable e) {
            // 其它异常：不泄露细节
            log.error("[gateway]-异常-系统 path={} method={}",
                    request.path(), request.method(), e);
            return respond(500, GatewayErrorCode.ROUTE_LOAD_FAILED, "网关处理请求失败");
        }
    }

    private ServerResponse respond(int status, ResCode resCode, String message) {
        return ServerResponse.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Result.fail(status, resCode.getCode(), message));
    }
}
