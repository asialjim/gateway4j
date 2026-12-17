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
package com.asialjim.gateway4j.webmvc.error;

import com.asialjim.gateway4j.error.GatewayErrorCode;
import com.asialjim.standard4j.exception.BusinessException;
import com.asialjim.standard4j.exception.ResCode;
import com.asialjim.standard4j.result.Result;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 错误响应 —— 让 WebMVC 栈的格式与 WebFlux 栈一致。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>WebMVC 栈里 {@code DynamicRouteFunction.route()} 匹配不到路由时返回空，
 * 由 Spring MVC 的默认机制走 {@code /error}——返回的是 Boot 的原始结构：
 *
 * <pre>
 * {"timestamp":"...","status":404,"error":"Not Found","path":"/nope"}
 * </pre>
 *
 * <p>而 WebFlux 栈返回的是 {@code standard4j} 的 {@link Result}：
 *
 * <pre>
 * {"success":"false","status":404,"code":"GW.ROUTE.NOT.FOUND","message":"没有匹配的路由","data":null}
 * </pre>
 *
 * <p><b>同一个网关产品，两个栈的错误响应必须逐字段一致</b>——否则使用方从 WebMVC
 * 切到 WebFlux 时，前端的错误处理全部要改。而这正是"两套栈、一套核心"的意义所在。
 *
 * <h2>为什么实现 ErrorController 而不是 @ControllerAdvice</h2>
 *
 * <p>{@code RouterFunction} 匹配不到时不抛异常——它返回空 {@code Optional}，
 * Spring MVC 直接转成 404。没有异常可捕获，{@code @ControllerAdvice} 用不上。
 *
 * <p>{@link ErrorController} 是 Boot 为"容器级错误页"留的钩子，正好覆盖这个场景。
 * 它是个空接口，靠 {@code @RequestMapping("/error")} 生效——Boot 的
 * {@code BasicErrorController} 有 {@code @ConditionalOnMissingBean(ErrorController.class)}，
 * 我们注册之后它会自动退让。
 *
 * @author Asial Jim
 */
@Slf4j
@RestController
public class GatewayErrorController implements ErrorController {

    /** Boot 的错误路径，可用 {@code server.error.path} 覆盖 */
    private static final String ERROR_PATH = "${server.error.path:/error}";

    @RequestMapping(ERROR_PATH)
    public ResponseEntity<Result<?>> handle(HttpServletRequest request) {

        int status = statusOf(request);
        Throwable error = errorOf(request);

        int finalStatus;
        String code;
        String message;

        if (error instanceof BusinessException be) {
            // 业务异常：状态码和业务码都来自 ResCode
            finalStatus = be.getStatus();
            code = be.resCode().getCode();
            message = be.getMessage();

            if (log.isDebugEnabled())
                log.debug("[gateway]-错误页-业务 {} path={}",
                        message, request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI));

        } else {
            finalStatus = status;
            ResCode resCode = switch (status) {
                case 404 -> GatewayErrorCode.ROUTE_NOT_FOUND;
                default -> GatewayErrorCode.ROUTE_LOAD_FAILED;
            };
            code = resCode.getCode();
            // 不泄露内部细节——只给通用文案，细节进日志
            message = status == 404 ? "没有匹配的路由" : "网关处理请求失败";

            if (error != null)
                log.error("[gateway]-错误页-系统 status={} path={}",
                        status, request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI), error);
        }

        return ResponseEntity.status(HttpStatusCode.valueOf(finalStatus))
                .body(Result.fail(finalStatus, code, message));
    }

    /** 状态码来自容器的错误属性；拿不到时按 500 处理 */
    private static int statusOf(HttpServletRequest request) {
        Object value = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        return value instanceof Integer i ? i : 500;
    }

    /** 容器可能把异常放在 attribute 里，也可能是包装过的 {@code ServletException} */
    private static Throwable errorOf(HttpServletRequest request) {
        Object value = request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
        return value instanceof Throwable t ? t : null;
    }
}
