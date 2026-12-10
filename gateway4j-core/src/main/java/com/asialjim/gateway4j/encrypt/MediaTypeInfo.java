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

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * 媒体类型的最小模型 —— 不引入 Spring 的 {@code MediaType}。
 *
 * <p>加解密器靠它判断"这个请求体我管不管"。只保留三段：type / subtype / charset，
 * 参数（如 {@code boundary}）丢弃——加解密不关心它们。
 *
 * @param type    主类型，小写，如 {@code application}
 * @param subtype 子类型，小写，如 {@code json}
 * @param charset 字符集，缺省 UTF-8
 * @author Asial Jim
 */
public record MediaTypeInfo(String type, String subtype, Charset charset) {

    public static final MediaTypeInfo JSON = new MediaTypeInfo("application", "json", StandardCharsets.UTF_8);
    public static final MediaTypeInfo FORM = new MediaTypeInfo("application", "x-www-form-urlencoded", StandardCharsets.UTF_8);
    public static final MediaTypeInfo TEXT = new MediaTypeInfo("text", "plain", StandardCharsets.UTF_8);
    public static final MediaTypeInfo OCTET_STREAM = new MediaTypeInfo("application", "octet-stream", StandardCharsets.UTF_8);

    public MediaTypeInfo {
        Objects.requireNonNull(type, "type 不能为空");
        Objects.requireNonNull(subtype, "subtype 不能为空");
        type = type.toLowerCase(Locale.ROOT);
        subtype = subtype.toLowerCase(Locale.ROOT);
        charset = charset == null ? StandardCharsets.UTF_8 : charset;
    }

    /**
     * 解析 {@code Content-Type} 头。
     *
     * @param contentType 形如 {@code application/json;charset=UTF-8}
     * @return 解析结果；无法解析时返回 {@code null}
     */
    public static MediaTypeInfo parse(String contentType) {
        if (contentType == null || contentType.isBlank())
            return null;

        String[] parts = contentType.split(";");
        String full = parts[0].trim();
        int slash = full.indexOf('/');
        if (slash <= 0 || slash == full.length() - 1)
            return null;

        Charset charset = StandardCharsets.UTF_8;
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                try {
                    charset = Charset.forName(p.substring(8).trim());
                } catch (Exception ignored) {
                    // 非法 charset 就按 UTF-8，不因为一个参数让整条路由不可用
                }
            }
        }

        return new MediaTypeInfo(full.substring(0, slash), full.substring(slash + 1), charset);
    }

    /** 还原成 {@code Content-Type} 头 */
    public String value() {
        return this.type + "/" + this.subtype + ";charset=" + this.charset.name();
    }

    /** 子类型是否包含某关键字，如 {@code contains("json")} */
    public boolean contains(String keyword) {
        return this.subtype.contains(keyword.toLowerCase(Locale.ROOT));
    }
}
