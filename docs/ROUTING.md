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
        boolean fallback,          // 转发失败是否兜底
        int     order,             // 优先级，小的先匹配
        String  desc               // 备注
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
| `fallback` | 转发失败时是否有兜底响应 | `false` |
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
| `responseEncrypt: true` | `encryptFilter` 响应体加密 |

### 完整顺序及其理由

```text
globalException     最外层，任何异常都能兜住
  trace             traceId 要尽早可用，后续日志都带上
    anno/auth       认证在解密之前 —— 先确认身份，再处理内容
      decrypt       解密在认证之后 —— 未认证的请求不该消耗解密算力
        proxy       构造代理请求（含 stripParts 路径截断）→ 上游服务
        encrypt     响应侧
```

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

    // 最内层：转发
    HandlerFunction<ServerResponse> handler =
            request -> proxy.exchange(buildProxyRequest(spec, request));

    // 后加的在外层，所以倒序套
    if (spec.responseEncrypt())
        handler = handler.filter(encryptFilter);
    if (spec.requestDecrypt())
        handler = handler.filter(decryptFilter);

    handler = handler.filter(spec.auth() ? authFilter : annoFilter);
    handler = handler.filter(traceFilter);
    handler = handler.filter(globalExceptionFilter);

    return handler;
}
```

**`HandlerFunction.filter(...)`** 是 Spring MVC 的标准方法，返回一个新的 `HandlerFunction`——外层包装内层。

### WebFlux 版：`GatewayFilter`

```java
public interface GatewayFilter extends ShortcutConfigurable {
    Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain);
}
```

**链式**——调 `chain.filter(exchange)` 就是"交给下一个"。

```java
List<GatewayFilter> weave(RouteSpec spec) {
    List<GatewayFilter> chain = new ArrayList<>();

    chain.add(globalExceptionFilter);
    chain.add(traceFilter);
    chain.add(spec.auth() ? authFilter : annoFilter);
    if (spec.requestDecrypt())
        chain.add(decryptFilter);
    // 路径截断通过 StripPrefix GatewayFilter 实现
    if (spec.stripParts() > 0)
        chain.add(stripPrefixFilter(spec.stripParts()));
    if (spec.responseEncrypt())
        chain.add(encryptFilter);

    return chain;
}
```

**注意 WebFlux 版的 `StripPrefix` 是个真过滤器**——因为它操作的是 `ServerWebExchange` 里的请求路径，改起来比 MVC 版重。这也是两套实现的一个实际差异。

### 两套的对应关系

| 顺序 | WebMVC | WebFlux |
|---|---|---|
| 1 | `globalExceptionFilter`（`HandlerFilterFunction`） | `GlobalExceptionFilter`（`GatewayFilter`） |
| 2 | `traceFilter` | `TraceFilter` |
| 3 | `authFilter` / `annoFilter` | `AuthFilter` / `AnnoFilter` |
| 4 | `decryptFilter` | `DecryptFilter` |
| 5 | 路径截断在 `buildProxyRequest` 里 | `StripPrefix` 过滤器 |
| 6 | `encryptFilter`（响应侧） | `EncryptFilter`（响应侧） |

**语义完全一致，实现各自贴合框架。**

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

    # 兜底：未匹配的路由（SCC 不匹配时走这里）
    - name: fallback-404
      path: /**
      service: fallback-service
      stripParts: 0
      auth: false
      fallback: true
      order: 9999
      desc: 兜底
```

**`order` 的意义**：`/api/user/**` 和 `/**` 都能匹配 `/api/user/123`。`order` 小的先匹配，所以业务路由的 `order` 必须小于兜底路由。

## 相关文档

- [ARCHITECTURE.md](ARCHITECTURE.md) — 分层与 `RouteLoader` 编排
- [SOURCES.md](SOURCES.md) — 路由从哪来
- [SECURITY.md](SECURITY.md) — 认证与身份注入
