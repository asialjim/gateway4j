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
package com.asialjim.gateway4j.route;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 路径模式匹配 —— 不依赖 Spring 的 {@code PathPattern}。
 *
 * <p>{@code core} 不能引入 Spring，所以这里自己实现一套最小的语义，只覆盖网关真正用到的部分：
 *
 * <ul>
 *   <li>{@code /api/user}      —— 精确匹配</li>
 *   <li>{@code /api/*}         —— 匹配一段（不含 {@code /}）</li>
 *   <li>{@code /api/**}        —— 匹配剩余任意多段（含空）</li>
 *   <li>{@code /api/{id}}      —— 匹配一段并捕获，段内容非空</li>
 * </ul>
 *
 * <p><b>为什么不用 Spring 的 {@code PathPattern}</b>：它是 {@code spring-web} 的类型，
 * 出现在 {@code core} 里就把 core 绑死在 Spring 上了。自己实现的正则版本在几千条路由下
 * 单次匹配是微秒级，够用。
 *
 * <p><b>编译一次，反复使用。</b> {@link RouteLoader} 加载时构造，缓存在
 * {@link CompiledRoute} 里，请求路径上不再重复解析。
 *
 * @author Asial Jim
 */
public final class RoutePattern {

    private final String raw;
    private final Pattern regex;
    private final List<String> variables;

    private RoutePattern(String raw, Pattern regex, List<String> variables) {
        this.raw = raw;
        this.regex = regex;
        this.variables = List.copyOf(variables);
    }

    /**
     * 编译一个路径模式。
     *
     * @param path 形如 {@code /api/user/**}
     * @return 编译结果
     * @throws IllegalArgumentException path 不是以 {@code /} 开头
     */
    public static RoutePattern compile(String path) {
        if (path == null || !path.startsWith("/"))
            throw new IllegalArgumentException("path 必须以 / 开头: " + path);

        StringBuilder sb = new StringBuilder("^");
        List<String> variables = new ArrayList<>();

        // 按段处理，避免 /** 和 {var} 混在一起时切错
        String[] segments = path.split("/", -1);
        for (int i = 1; i < segments.length; i++) {
            String seg = segments[i];
            boolean last = (i == segments.length - 1);

            if ("**".equals(seg)) {
                // /** 只在末尾有意义：匹配剩余任意多段（含零段）
                sb.append(last ? "(?:/.*)?" : "/.*");
                continue;
            }

            if ("*".equals(seg)) {
                sb.append("/[^/]+");
                continue;
            }

            if (seg.startsWith("{") && seg.endsWith("}") && seg.length() > 2) {
                variables.add(seg.substring(1, seg.length() - 1));
                sb.append("/[^/]+");
                continue;
            }

            // 普通段：转义正则元字符
            sb.append('/').append(Pattern.quote(seg));
        }

        // 根路径 / 单独处理
        if (segments.length == 1)
            sb.append('/');

        sb.append('$');
        return new RoutePattern(path, Pattern.compile(sb.toString()), variables);
    }

    /** 判断一个请求路径是否匹配。 */
    public boolean matches(String requestPath) {
        return requestPath != null && this.regex.matcher(requestPath).matches();
    }

    public String raw() {
        return this.raw;
    }

    /** 模式里声明的变量名（{@code {id}} → {@code id}），按出现顺序 */
    public List<String> variables() {
        return this.variables;
    }

    /** 编译后的正则，调试用 */
    public Pattern regex() {
        return this.regex;
    }

    @Override
    public String toString() {
        return this.raw;
    }
}
