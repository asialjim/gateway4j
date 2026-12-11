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
package com.asialjim.gateway4j.webflux.config;

import com.asialjim.gateway4j.route.PollingPolicy;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * WebFlux 适配层的配置。
 *
 * <p>字段与 WebMVC 版的 {@code GatewayWebMvcProperties} <b>完全一致</b>——
 * 同一个 {@code gateway.identity.headers} 配置在两套栈下都生效。
 *
 * <p>两个 {@code @ConfigurationProperties} 类用同一个 prefix 是允许的：
 * Spring 的松散绑定各取所需，不会互相干扰。
 *
 * @author Asial Jim
 */
@Data
@ConfigurationProperties(prefix = "gateway")
public class GatewayWebFluxProperties {

    private Polling polling = new Polling();
    private Identity identity = new Identity();

    @Data
    public static class Polling {
        private Duration interval = Duration.ofSeconds(60);
        private double jitterRatio = 0.2;
        private Duration maxBackoff = Duration.ofMinutes(5);
        private int failureAlarmAt = 5;

        public PollingPolicy toPolicy() {
            return new PollingPolicy(this.interval, this.jitterRatio, this.maxBackoff, this.failureAlarmAt);
        }
    }

    @Data
    public static class Identity {
        /**
         * 需要抹掉并重新写入的身份头。
         *
         * <p>{@code auth: true} 的路由会先删这些头再写入网关签名后的值；
         * {@code auth: false} 的路由只删不写。
         *
         * <p><b>这个列表必须覆盖下游所有会读的身份头</b>——漏一个就是一个伪造入口。
         */
        private List<String> headers = new ArrayList<>(List.of(
                "x-user-id",
                "x-session-id",
                "x-timestamp",
                "x-nonce",
                "x-sign"
        ));
    }
}
