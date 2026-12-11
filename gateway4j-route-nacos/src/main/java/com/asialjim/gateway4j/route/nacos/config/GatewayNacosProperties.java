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
package com.asialjim.gateway4j.route.nacos.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Nacos 介质配置。
 *
 * <pre>
 * gateway:
 *   nacos:
 *     server-addr: 
 *     namespace: 
 *     group: DEFAULT_GROUP
 *     data-id: route.yaml
 *     username: 
 *     password: 
 *     timeout-ms: 3000
 * </pre>
 *
 * @author Asial Jim
 */
@Data
@ConfigurationProperties(prefix = "gateway.nacos")
public class GatewayNacosProperties {

    /** Nacos 服务地址，如 {@code 127.0.0.1:8848} */
    private String serverAddr = "127.0.0.1:8848";

    /** 命名空间 ID，为空时用 public */
    private String namespace;

    /** 配置分组 */
    private String group = "DEFAULT_GROUP";

    /** 配置 Data ID —— Nacos 里的文件名 */
    private String dataId = "route.yaml";

    private String username;
    private String password;

    /** getConfig 的超时，毫秒 */
    private int timeoutMs = 3000;
}
