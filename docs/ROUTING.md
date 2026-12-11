# 路由模型与热更新

> 路由模型（`RouteSpec` / `RouteSnapshot`）在 WebMVC 和 WebFlux 两套栈下**完全一致**。
> 差异只在过滤器编织那一层——本文给出两套实现。

## `RouteSpec`

一条路由的全部声明。不可变 record，构造期校验。

```java
public record RouteSpec(
        String  name,              // 唯一标识，也是 RouteDefinition 的 id
        String  path,              // /api/user/**
        String  service,           // user-service 或 lb://user-service
        int     stripParts,        // StripPrefix 的段数
        boolean auth,              // 要不要认证
        boolean requestDecrypt,    // 要不要解请求体
        boolean responseEncrypt,   // 要不要加响应体
        int     order,             // 优先级，小的先匹配
        String  desc,              // 备注
        CredentialSource credential // 从哪读凭证
) { }
```

### 字段语义

| 字段 | 说明 | 默认值 |
|---|---|---|
| `name` | 路由唯一标识。同时用作 `RouteDefinition.id`，重复会被 `RouteValidator` 拦下 | 必填 |
| `path` | Path 断言的路由模式，**必须 `/` 开头**。支持 `*` / `**` / `{var}`（Spring 的 `PathPattern` 语法） | 必填 |
| `service` | 转发目标。不含 `://` 时自动补成 `lb://`（走服务发现） | 必填 |
| `stripParts` | `StripPrefix` 的段数。`/api/user/123` + `stripParts=2` → `/123` | `0` |
| `auth` | `true` → 走 `AuthFilter`；`false` → 走 `AnnoFilter`（只打日志） | `false` |
| `requestDecrypt` | `true` → 请求体交给 `RequestDecryptor` | `false` |
| `responseEncrypt` | `true` → 响应体交给 `ResponseEncryptor` | `false` |
| `credential` | 这条路由从哪读凭证（Cookie / 头 / Bearer） | `x-web4j-token` 请求头 |
| `order` | 路由匹配优先级，小的先匹配 | `0` |
| `desc` | 备注，只用于日志和路由表打印 | `""` |

### 没有 `prefix` 字段

早期版本同时有 `prefix` 和 `path`，实际使用中两者语义重叠且容易配错（`prefix` + `path` 拼起来才是真正的匹配模式）。现在只保留完整的 `path`。

**要按前缀分组**：在 `path` 里直接写完整模式，或者用 `desc` 标注分组。

### 构造期校验

```java
public RouteSpec {
    Objects.requireNonNull(name, "name 不能为空");
    Objects.requireNonNull(path, "path 不能为空");
    Objects.requireNonNull(service, "service 不能为空");
    if (!path.startsWith("/"))
        throw new IllegalArgumentException("path 必须以 / 开头: " + path);
    if (stripParts < 0)
        throw new IllegalArgumentException("stripParts 不能为负: " + stripParts);
}
```

**非法路由根本创建不出来。** 这样 `RouteLoader.reload()` 里不需要"跳过坏路由"的逻辑——坏路由在进入集合之前就已经失败了。

### 跨路由校验

单条合法不代表一批合法。`RouteValidator` 只处理跨路由的问题：

```java
public interface RouteValidator {
    List<RouteSpec> validate(List<RouteSpec> routes) throws RouteLoadException;

    /** 默认实现只检查 name 重复 */
    static RouteValidator standard() { ... }
}
```

**为什么 `name` 重复是严重问题**：`RouteDefinition.id` 重复时，SCC 的行为是未定义的——可能覆盖，可能都不生效。两条路由争一个 id，最终哪条生效取决于内部哈希顺序，是那种"线上偶发 404、本地复现不了"的故障。

## 过滤器编织

`RouteSpec` → 过滤器链的转换。两套栈的 API 不同，**顺序和语义完全相同**。

### 固定部分（每条路由都有）

```text
globalException     全局异常 → 统一错误响应
trace               链路追踪 → 生成或透传 traceId
```

路径截断（`stripParts`）不占独立过滤器——它在构造代理请求时改 URL，少一层调用开销。

### 按开关部分

| 开关 | 加什么 |
|---|---|
| `auth: true` | `authFilter` 用户认证 + 身份注入 |
| `auth: false` | `annoFilter` 抹掉伪造的身份头 |
| `requestDecrypt: true` | `decryptFilter` 请求体解密 |
| `responseEncrypt: true` | WebMVC 用 Servlet Filter，WebFlux 用 `Gateway4jEncrypt`（见下文「响应加密」） |

### 凭证来源按路由配

`credential` 决定 `authFilter` 从哪读凭证——各条路由可以完全不同：

```yaml
gateway:
  routes:
    - name: admin
      path: /api/admin/**
      credential:
        type: COOKIE
        tokenKey: X-SESSION-ID
        csrfKey: X-CSRF-TOKEN

    - name: rest
      path: /api/rest/**
      credential:
        type: BEARER

    - name: app
      path: /api/app/**
      credential:
        type: HEADER
        tokenKey: x-app-token
```

**读出来之后往哪写，是全局统一的**（`web4j.identity.*`）——下游只认一套头。

详见 [SECURITY.md](SECURITY.md#凭证来源按路由配不按全局配)。

### 完整顺序及其理由

```text
globalException     最外层，任何异常都能兜住
  trace             traceId 要尽早可用，后续日志都带上
    anno/auth       认证在解密之前 —— 先确认身份，再处理内容
      decrypt       解密在认证之后 —— 未认证的请求不该消耗解密算力
        proxy       构造代理请求（含 stripParts 路径截断）→ 上游服务
```

**响应加密不在这条链里**（WebMVC 栈）。原因见下文「响应加密：为什么它是个例外」。

`HandlerFilterFunction` 拿到的 `ServerResponse` 没有 body getter——body 在 handler 执行完后才由框架写出，链上的过滤器改不了内容。所以响应加密必须换一层实现。

**`auth` 必须在 `decrypt` 之前**。反过来的后果：任何人发个畸形加密包过来，网关先花 CPU 解密，再发现没认证——这是不需要任何凭证的 DoS 面。

### WebMVC 版：`HandlerFilterFunction`

```java
@FunctionalInterface
public interface HandlerFilterFunction<T extends ServerResponse, R extends ServerResponse> {
    R filter(ServerRequest request, HandlerFunction<T> next) throws Exception;
}
```

**比 WebFlux 简单**——没有 `ServerWebExchange`、没有 `Mono` 包装，就是"拿请求、调下一个、返回响应"。

```java
HandlerFunction<ServerResponse> weave(RouteSpec spec, ProxyExchange proxy) {

    // 最内层：转发到上游
    HandlerFunction<ServerResponse> handler = request -> proxy.exchange(
            proxy.request(request)
                 .method(request.method())
                 .uri(TargetUriBuilder.build(spec, request.path(), request.uri().getQuery()))
                 .build());

    // 后加的在外层，所以倒序套。HandlerFunction 本身没有 filter() 方法
    //（那是 RouterFunction 的），只能手动包 lambda。
    if (spec.requestDecrypt())
        handler = wrap(new RequestDecryptFilter(decryptors), handler);

    handler = wrap(spec.auth()
            ? new AuthFilter(authenticator, identityInjector)
            : new AnnoFilter(identityHeaders), handler);

    handler = wrap(new TraceFilter(), handler);
    handler = wrap(new GlobalExceptionFilter(), handler);

    return handler;
}

private static HandlerFunction<ServerResponse> wrap(
        HandlerFilterFunction<ServerResponse, ServerResponse> filter,
        HandlerFunction<ServerResponse> next) {
    return request -> filter.filter(request, next);
}
```

**注意 `wrap` 这个私有方法**：`RouterFunction` 有 `filter(...)`，`HandlerFunction` **没有**。写成 `handler.filter(...)` 编译不过——这是踩过的坑。

响应加密不在这段代码里，原因见下文。

### WebFlux 版：`GatewayFilter`

```java
public interface GatewayFilter extends ShortcutConfigurable {
    Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain);
}
```

**链式**——调 `chain.filter(exchange)` 就是"交给下一个"。

**但 WebFlux 栈里没有 `weave` 方法**。原因是 SCC 的路由模型不同：

`RouteDefinition` 里存的是 `FilterDefinition`——**只有名字和参数**，真正的 `GatewayFilter` 由 `GatewayFilterFactory` 在重建路由表时按名字创建。

所以这里写的是名字，不是实例：

```java
private RouteDefinition convert(RouteSpec spec) {
    RouteDefinition definition = new RouteDefinition();
    definition.setId(spec.name());
    definition.setUri(URI.create(spec.resolvedService()));

    PredicateDefinition predicate = new PredicateDefinition();
    predicate.setName("Path");
    predicate.addArg("pattern", spec.path());
    definition.setPredicates(List.of(predicate));

    List<FilterDefinition> filters = new ArrayList<>();

    // 顺序即声明顺序 —— 与本文件开头的顺序图一致
    filters.add(named(spec.auth() ? "Gateway4jAuth" : "Gateway4jAnno"));

    if (spec.requestDecrypt())
        filters.add(named("Gateway4jDecrypt"));

    if (spec.stripParts() > 0) {
        FilterDefinition strip = named("StripPrefix");
        strip.addArg("parts", String.valueOf(spec.stripParts()));
        filters.add(strip);
    }

    if (spec.responseEncrypt())
        filters.add(named("Gateway4jEncrypt"));

    definition.setFilters(filters);
    return definition;
}
```

**注意 WebFlux 版的 `StripPrefix` 是个真过滤器**——因为它操作的是 `ServerWebExchange` 里的请求路径。WebMVC 版则在构造代理请求时改 URL，不占一层。这是两套实现的实际差异。

**还有一点**：自定义的 `Gateway4jAuth` / `Gateway4jAnno` / `Gateway4jDecrypt` / `Gateway4jEncrypt` 四个 factory **必须由自动配置用 `@Bean` 注册**，不能标 `@Component`。使用方的 `@SpringBootApplication` 只扫自己的包，扫不到库里的类——实测会报：

```text
Unable to find GatewayFilterFactory with name Gateway4jAnno
```

这是库的通用原则：**库里任何要被容器发现的 Bean 都必须显式装配**。

### 两套的对应关系

| 能力 | WebMVC | WebFlux |
|---|---|---|
| 异常兜底 | `GlobalExceptionFilter`（`HandlerFilterFunction`） | 由 SCC 的 `ErrorWebExceptionHandler` 承担 |
| trace | `TraceFilter`（`HandlerFilterFunction`） | 未实现（可用 SCC 全局过滤器补） |
| 认证 | `AuthFilter` | `Gateway4jAuth` factory |
| 匿名抹头 | `AnnoFilter` | `Gateway4jAnno` factory |
| 请求解密 | `RequestDecryptFilter` | `Gateway4jDecrypt` factory |
| 路径截断 | 在 `TargetUriBuilder` 里改 URL，不占一层 | `StripPrefix` factory |
| 响应加密 | `RouteResponseEncryptFilter`（**Servlet Filter**） | `Gateway4jEncrypt` factory（**order = -2**） |

**语义一致，实现各自贴合框架**——但两个例外下面单独说。

### 响应加密：为什么它在两条链之外

这是整个网关里唯一"不能用同一套办法做"的能力。

#### WebMVC：`ResponseBodyAdvice` 和 `HandlerFilterFunction` 都不行

**试过 `ResponseBodyAdvice`，`beforeBodyWrite` 一次都没被调用。**

原因：`ProxyExchange.exchange(...)` 返回的 `ServerResponse` **直接写响应，不经过 `HttpMessageConverter`**——而 `ResponseBodyAdvice` 只挂在消息转换器链上。这个方案对普通 Controller 有效，对网关转发无效。

**`HandlerFilterFunction` 也不行**：Spring 7 的 `ServerResponse` 没有 body getter，body 在 handler 执行完后才写出。

**实际用的是 Servlet Filter + `ContentCachingResponseWrapper`**：

```text
Servlet Filter 进来
  → 包一层 ContentCachingResponseWrapper（把写出的内容缓存在内存）
  → chain.doFilter（DispatcherServlet → DynamicRouteFunction → 转发上游）
  → 回来后：
      读 request attribute 拿到 RouteSpec
      要加密 → 读缓存的 body → 加密 → 直接写原始 response
      不加密 → copyBodyToResponse 原样吐出
```

#### 但 `ProxyExchange` 不透传上游响应头

诊断输出：

```text
path=/enc/get  contentType=null  status=200  bodyLen=287  headers=[]
```

**body 进去了（287 字节），但 header 一个都没有。** `ProxyExchange.exchange()` 只把 body 写进 `HttpServletResponse`，不复制上游头。

拿不到 `Content-Type` 就无法判断"哪个加密器支持这个类型"，只能跳过。

**解法是用 `RequestBuilder.responseConsumer` 钩子先捕获**：

```java
ProxyExchange.Request proxyRequest = proxy.request(request)
        .method(request.method())
        .uri(target)
        .responseConsumer((response, serverResponse) -> {
            var headers = response.getHeaders();
            if (headers.getContentType() != null)
                request.servletRequest().setAttribute(
                        RouteResponseEncryptFilter.CONTENT_TYPE_ATTRIBUTE,
                        headers.getContentType().toString());
        })
        .build();
```

`ProxyExchange.Response extends HttpMessage`，所以有 `getHeaders()`。捕获时机在 `exchange()` 内部、写响应之前——正好够。

Filter 里优先读这个 attribute，`cached.getContentType()` 只作兜底。

**还有一条传递链**：`HandlerFilterFunction` 知道 `RouteSpec` 但看不到 body，Servlet Filter 看得到 body 但不知道走的是哪条路由。两者的桥是 request attribute：

```java
// DynamicRouteFunction 匹配成功时写入
request.servletRequest().setAttribute(MatchedRouteHolder.ATTRIBUTE, spec);

// RouteResponseEncryptFilter 读取
RouteSpec spec = MatchedRouteHolder.get(request);
```

用 request attribute 而不是 `ThreadLocal`：虚拟线程下 ThreadLocal 不会串，但 Spring MVC 可能切到异步处理，执行线程不保证相同。attribute 是"跟着请求走"的。

#### WebFlux：order 必须小于 -1

`NettyWriteResponseFilter` 的 order 是 **-1**，负责把上游响应写回客户端。如果加密 filter 用默认 order **0**，它就排在内层——那时 Netty 已经拿着**原始** response 了，`ServerHttpResponseDecorator` 根本不生效。

实测 `writeWith` **一次都没进**。

```java
private static final int ORDER = -2;

return new OrderedGatewayFilter((exchange, chain) -> {
    ServerHttpResponse decorated = new ServerHttpResponseDecorator(exchange.getResponse()) { ... };
    return chain.filter(exchange.mutate().response(decorated).build());
}, ORDER);
```

**还要覆盖 `writeAndFlushWith`**。`NettyWriteResponseFilter` 根据上游是否 flush 走不同方法：

```java
@Override
public Mono<Void> writeAndFlushWith(Publisher<? extends Publisher<? extends DataBuffer>> body) {
    // 双层 Publisher 摊平再走统一逻辑
    return writeWith(Flux.from(body).flatMap(Flux::from));
}
```

只覆盖 `writeWith` 会漏掉流式响应。

### 代价

**两套栈的响应加密都会把整个响应体读进内存**——不读空就没法加密。大文件下载这类场景应该关掉 `responseEncrypt`。

## 热更新语义

### 全有或全无

```text
reload()
  ├─ source.load()              失败 → 抛异常，旧快照保留
  ├─ validator.validate()       失败 → 抛异常，旧快照保留
  ├─ new RouteSnapshot(...)     构建成功
  └─ current.set(next)          原子替换 —— 这里是唯一的写点
```

任何一步失败，`current` 保持不变。**没有"部分更新"这个中间状态。**

### 为什么这条这么重要

参考实现的写法是：

```java
clearRoutes();                               // 先清空
for (RouteDef r : newRoutes) {
    RouteDefinition d = convert(r);          // 某条失败了？
    save(d).block();                         // 跳过这一条
}
```

假设第 500 条转换失败（`service` 为空）：

- 前 499 条已生效
- 第 500 条及之后的路由**消失了**
- 旧路由已经清空，回不去
- 结果：对应的服务全部 404，而配置文件看起来是正确的

**故障现象与原因之间没有任何关联**，这是最耗时的一类排查。

### 变更通知

```java
public interface RouteChangeListener {
    void onRouteChanged(RouteSnapshot snapshot);
}
```

两套栈的响应方式不同：

| 栈 | 收到通知后做什么 |
|---|---|
| **WebMVC** | 什么都不用做——`DynamicRouteFunction` 每次请求都读 `loader.current()`，快照一换，下次请求自然用新的 |
| **WebFlux** | 发布 `RefreshRoutesEvent`，SCC 重建路由表（重新调 `getRouteDefinitions()`） |

**WebMVC 是"拉"模型**：路由匹配时读最新快照，天然热更新。
**WebFlux 是"推"模型**：必须通知 SCC 去重建。

**通知在快照替换之后发**——监听者读 `loader.current()` 时拿到的已经是新快照。

## 一次 reload 的并发行为

```text
线程 A: reload() 持锁 → 构建 → current.set(v2) → 通知
线程 B: reload() 等锁 ...
读线程: loader.current() → 立刻拿到 v1 或 v2，不会看到中间状态
```

- **读无锁**：`AtomicReference.get()`
- **写串行**：`ReentrantLock` 保证不会有两个线程同时构建
- **不阻塞读**：写锁不影响读

如果 reload 耗时较长（比如介质查询慢），读线程照常服务旧快照，不受影响。这就是为什么用快照而不是原地修改。

## 配置示例

```yaml
gateway:
  routes:
    # 需要认证的业务接口
    - name: user-service
      path: /api/user/**
      service: user-service
      stripParts: 2
      auth: true
      order: 10
      desc: 用户中心

    # 公开接口：跳过认证
    - name: public-api
      path: /api/public/**
      service: public-service
      stripParts: 2
      auth: false
      order: 20
      desc: 公开数据

    # 需要解密的支付回调
    - name: pay-callback
      path: /api/pay/notify
      service: pay-service
      stripParts: 2
      auth: true
      requestDecrypt: true
      responseEncrypt: true
      order: 5
      desc: 支付回调（加密报文）

    # 兜底：未匹配的路由
    - name: fallback-404
      path: /**              # 匹配一切
      service: fallback-service
      stripParts: 0
      auth: false
      order: 9999            # 排在所有业务路由之后
      desc: 兜底
```

**`order` 的意义**：`/api/user/**` 和 `/**` 都能匹配 `/api/user/123`。`order` 小的先匹配，所以业务路由的 `order` 必须小于兜底路由。

**兜底不需要专门的开关**——`path: /**` + 最大 `order` 就够了。（早期版本有个 `fallback: true` 字段，但没有任何代码读它，已删除。）

## 相关文档

- [ARCHITECTURE.md](ARCHITECTURE.md) — 分层与 `RouteLoader` 编排
- [SOURCES.md](SOURCES.md) — 路由从哪来
- [SECURITY.md](SECURITY.md) — 认证与身份注入
