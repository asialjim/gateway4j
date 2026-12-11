# gateway4j 架构

## 定位

`gateway4j` 是**库**，不是应用，也不是脚手架。

它提供四件事：

```text
① 路由模型        RouteSpec / RouteSnapshot —— 一条路由长什么样
② 热更新编排      RouteLoader —— 加载、校验、原子替换、通知
③ 两套框架适配    WebMVC（RouterFunction） / WebFlux（RouteDefinitionRepository）
④ SPI 契约        RouteSource / Authenticator / IdentityInjector / 加解密
```

它**不提供**：

```text
✗ 路由存储        由使用方实现 RouteSource
✗ 认证实现        由使用方实现 Authenticator
✗ 加解密算法      由使用方实现 RequestDecryptor / ResponseEncryptor
✗ 配置中心客户端  由介质模块引入
✗ 栈的选择        用 WebMVC 还是 WebFlux 由你决定
```

## 技术选型

| 决策 | 选择 | 理由 |
|---|---|---|
| 基础框架 | Spring Cloud Gateway（**WebMVC + WebFlux 双栈**） | 两套并存，使用者按技术栈选 |
| 版本管理 | `spring-cloud-dependencies:2026.0.0` | 对应 Spring Boot 4.2.0 + Gateway 5.1.0 |
| 核心依赖 | 只有 `standard4j` | 复用 `ResCode`，保持零框架依赖 |
| 路由模型 | 不可变 record | 改了就该换新实例再原子替换 |
| 热更新语义 | 全有或全无 | 部分失败 = 部分路由消失，最难排查的故障 |
| 通知机制 | 推送优先 + 轮询兜底 | 不是所有介质都能推 |
| 过滤器 | 按路由编织 | 每条路由自己决定要不要认证/解密 |
| 加解密 | SPI，库不做实现 | 算法和密钥来源是部署决策 |
| 线程模型 | WebMVC 用虚拟线程，WebFlux 用 event loop | 各自的正确用法 |

## 双栈结构

```text
┌───────────────────────────────────────────────────────────────┐
│  组合 starter（6 个，纯 pom 聚合）                              │
│  webmvc-yaml / webmvc-nacos / webmvc-jdbccache4j                │
│  webflux-yaml / webflux-nacos / webflux-jdbccache4j             │
├───────────────────────────────────────────────────────────────┤
│  介质模块（3 个，与栈无关）                                     │
│  gateway4j-route-yaml / -nacos / -jdbccache4j                   │
├───────────────────────────────────────────────────────────────┤
│  栈适配层（二选一）                                             │
│  ┌──────────────────────┬──────────────────────┐               │
│  │ gateway4j-spring-     │ gateway4j-spring-     │               │
│  │ webmvc               │ webflux               │               │
│  │  + webmvc-starter    │  + webflux-starter    │               │
│  └──────────────────────┴──────────────────────┘               │
├───────────────────────────────────────────────────────────────┤
│  gateway4j-core                                                 │
│  路由模型 + SPI + RouteLoader                                   │
│  零框架依赖：没有 RouteDefinition / RouterFunction / Mono         │
└───────────────────────────────────────────────────────────────┘
```

**关键：介质层和栈适配层是正交的。**

```text
              ┌─ WebMVC 适配
介质（YAML）──┤
              └─ WebFlux 适配

介质换一个：YAML → Nacos     栈适配层一行不用改
栈换一个：WebMVC → WebFlux   介质实现一行不用改
```

这就是为什么介质模块叫 `gateway4j-route-xxx` 而不是 `gateway4j-spring-webmvc-route-xxx`——它跟栈没关系。

## 依赖方向

```text
                    standard4j（零依赖）
                         ↑
                 gateway4j-core
                    ↑          ↑
    gateway4j-spring-webmvc    gateway4j-spring-webflux
    ← gateway-server-webmvc    ← gateway-server-webflux
                    ↑          ↑
        gateway4j-route-yaml / -nacos / -jdbccache4j
        （只依赖 core，两边都能用）
                    ↑
        6 个组合 starter（纯 pom）
```

**`core` 里不能出现：**

```java
✗ GatewayFilter / RouteDefinition / ServerWebExchange     （WebFlux 类型）
✗ RouterFunction / HandlerFilterFunction / ServerRequest  （WebMVC 类型）
✗ Mono / Flux                                             （Reactor）
```

一旦出现，`core` 就被某一套栈绑死了，另一套得重写。

**`gateway4j` 不依赖 `web4j` / `sensitive4j`。**

认证想用 `web4j` 的 `SessionToken`？自己写个 `Authenticator` 桥接。脱敏想用 `sensitive4j`？网关不该知道字段语义。

## `RouteLoader`：编排核心

```text
                    ┌──────────────────┐
   RouteSource.load │                  │
        ────────────►   RouteLoader    │
                    │                  │
                    │  ① 调 load()      │──失败──► 保留旧快照，记日志，退避重试
                    │  ② 单条校验       │──失败──► 保留旧快照，抛异常
                    │  （record 构造期） │
                    │  ③ 跨条校验       │──失败──► 保留旧快照，抛异常
                    │  （name 重复）     │
                    │  ④ 构建快照       │
                    │  ⑤ 原子替换       │  ← 只有走到这里，路由才真正变化
                    │  ⑥ 通知监听者     │
                    └──────────────────┘
                             │
                             ▼
                    RouteChangeListener
                    ├─ WebMVC：重新构建 DynamicRouteFunction 的匹配缓存
                    └─ WebFlux：发布 RefreshRoutesEvent，SCC 重建路由表
```

### 关键：第 ⑤ 步之前，什么都不会变

```java
public RouteSnapshot reload() {
    // ①② 任何一步失败都会抛异常，current 保持不变
    List<RouteSpec> loaded = source.load();
    List<RouteSpec> valid  = validator.validate(loaded);

    RouteSnapshot next = new RouteSnapshot(
            version.incrementAndGet(), Instant.now(), valid, source.sourceId());

    this.current = next;                       // ⑤ 原子替换（唯一写点）
    listeners.forEach(l -> l.onRouteChanged(next));
    return next;
}
```

**失败时旧快照照常服务**——配置库挂了，网关不能跟着挂。

### 并发

```java
private final AtomicReference<RouteSnapshot> current;
private final AtomicLong version;
private final ReentrantLock reloadLock;      // 防止两次 reload 交叉
private final ExecutorService reloadExecutor; // 单线程，reload 本来就该串行
```

- **读无锁**：`current()` 就是 `AtomicReference.get()`
- **写串行**：`reload()` 持锁 + 单线程 executor

## `RouteSnapshot`：不可变的路由集

```java
public record RouteSnapshot(
        long            version,
        Instant         loadedAt,
        List<RouteSpec> routes,
        String          sourceId
) {
    public RouteSnapshot {
        routes = List.copyOf(routes);        // 防御性拷贝，外部改不了
    }
}
```

**`version` 单调递增**：日志里能看出"这是第几次加载"，出问题时挨个节点打日志、版本号不一致说明推送没到达。

**`routes` 用 `List.copyOf`**：拿 `snapshot.routes()` 想 `add` 会得到 `UnsupportedOperationException`，而不是悄悄改坏共享状态。

## 两套适配层的对接方式

### WebMVC：实现 `RouterFunction`

MVC 版**没有 `RouteDefinitionRepository`**。它的路由模型是 Spring MVC 标准的 `RouterFunction<ServerResponse>`——单一抽象方法接口：

```java
public interface RouterFunction<T extends ServerResponse> {
    Optional<HandlerFunction<T>> route(ServerRequest request);   // 唯一抽象方法
}
```

这就是动态路由的入口：

```java
public final class DynamicRouteFunction implements RouterFunction<ServerResponse> {

    private final RouteLoader     loader;
    private final ProxyExchange   proxy;
    private final RouteFilterChain weaver;

    @Override
    public Optional<HandlerFunction<ServerResponse>> route(ServerRequest request) {
        RouteSnapshot snapshot = loader.current();       // AtomicReference.get()，无锁

        for (RouteSpec spec : snapshot.routes()) {
            if (RoutePattern.of(spec.path()).matches(request.path())) {
                return Optional.of(weaver.weave(spec, proxy));
            }
        }
        return Optional.empty();
    }
}
```

**为什么不用 `RouterFunctions.Builder`**：`build()` 出来的 `RouterFunction` 不可变，而 Spring MVC 的 `RouterFunctionMapping` 在 `afterPropertiesSet()` 时把它拍平成映射表——运行期换 Bean 不生效，热更新做不到。

### WebFlux：实现 `RouteDefinitionRepository`

WebFlux 版提供了这个接口：

```java
public interface RouteDefinitionRepository extends RouteDefinitionLocator, RouteDefinitionWriter {
    Flux<RouteDefinition> getRouteDefinitions();
}
```

```java
public final class SnapshotRouteDefinitionRepository implements RouteDefinitionRepository {

    private final RouteLoader          loader;
    private final RouteDefinitionConverter converter;

    @Override
    public Flux<RouteDefinition> getRouteDefinitions() {
        return Flux.fromIterable(converter.convert(loader.current()));
    }

    // SCC 内部维护路由表，save/delete 是给 Actuator 端点用的，这里不用
    @Override public Mono<Void> save(Mono<RouteDefinition> route) { return Mono.empty(); }
    @Override public Mono<Void> delete(Mono<String> id) { return Mono.empty(); }
}
```

**SCC 只在重建路由表时调 `getRouteDefinitions()`**——所以这里可以放心用 `RouteLoader.current()` 拿快照，不需要缓存。

### 两条路的对比

| | WebMVC | WebFlux |
|---|---|---|
| 扩展点 | 实现 `RouterFunction.route()` | 实现 `RouteDefinitionRepository.getRouteDefinitions()` |
| 调用时机 | **每次请求** | 每次重建路由表 |
| 路由匹配 | 线性遍历 `RoutePattern`（纳秒/条） | SCC 内部哈希表 |
| 热更新 | 快照变了，下次请求自然用新的 | 发 `RefreshRoutesEvent` 让 SCC 重建 |

**WebMVC 每次请求都遍历**，听起来慢，但 `PathPattern` 是预编译的（`RouteLoader` 加载时编译，缓存进 `RoutePattern`），几千条路由的全量遍历在微秒级。对比一次 Redis 查询（几百微秒）可以忽略。

## 线程模型

### WebMVC + 虚拟线程

```yaml
spring:
  threads:
    virtual:
      enabled: true
```

**必配。** 不开的话每请求占一个平台线程，Tomcat 默认 200 个，网关撑不住几千并发。

**虚拟线程要求 Java 24+**：Java 21 的虚拟线程有个致命问题——`synchronized` 块会 pin 住载体线程。载体线程数 = CPU 核数，8 核机器上 8 个线程卡在 `synchronized` 里，整个应用停摆。

JEP 491（Java 24 正式）解决了这个问题。所以 `gateway4j` 的 WebMVC 栈**要求 Java 25**（LTS）。

| 位置 | 线程 | 阻塞可否接受 |
|---|---|---|
| `DynamicRouteFunction.route()` | 请求虚拟线程 | ✓ 纯内存匹配 |
| `Authenticator.authenticate()` | 请求虚拟线程 | ✓ 查 Redis/DB 时会 unmount |
| `RequestDecryptor.decrypt()` | 请求虚拟线程 | ✓ CPU 运算，无 IO 等待 |
| `RouteSource.load()` | 独立单线程 executor | ✓ 可能很慢，不占请求线程 |

**`cache4j` 这类同步库可以直接在请求路径调用**，不需要包 `supplyAsync`。

### WebFlux + event loop

WebFlux 栈下 **不能阻塞 event loop**：

| 位置 | 线程 | 阻塞可否接受 |
|---|---|---|
| `route()` / 过滤器 | event loop | ✗ **绝对不能** |
| `Authenticator.authenticate()` | `boundedElastic` | ✓ 用 `Authenticator.async(...)` 包装 |
| `RequestDecryptor.decrypt()` | event loop | ⚠ CPU 运算可接受，长耗时要切 |
| `RouteSource.load()` | 独立单线程 executor | ✓ 与请求线程无关 |

**`cache4j` 在 WebFlux 栈下只能在后台线程用**（`RouteSource.load()` 里），请求路径上不能碰。这是选 WebFlux 的主要代价。

```java
// WebFlux 适配层的认证过滤器
class ReactiveAuthFilter implements GatewayFilter {
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return Mono.fromFuture(
                Authenticator.async(authenticator, credential, boundedElastic))
                .flatMap(opt -> ...);
    }
}
```

### `RouteSource.load()` 在两边都用独立线程池

```java
public class RouteLoader {
    private final ExecutorService reloadExecutor =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "gateway4j-route-reload");
                t.setDaemon(true);
                return t;
            });

    public void reloadAsync() {
        reloadExecutor.submit(this::reload);
    }
}
```

单线程：`reload()` 本来就该串行（有 `ReentrantLock`），单线程池天然保证顺序。

**介质实现不需要关心栈**——`RouteSource.subscribe()` 的回调只负责发信号。

## 为什么过滤器按路由编织而非全局

参考项目的做法是把 `auth` / `requestDecrypt` / `responseEncrypt` 作为 `RouteSpec` 的字段，转换时决定要不要把对应过滤器加进这条路由的链。

好处：

- 公开接口不会走认证（省一次 Redis 查询）
- 只有需要解密的接口才解密（省 CPU）
- 一条路由的行为在配置里一眼可见

如果用全局过滤器 + 内部判断，每条路由都要查一次"我该不该认证"，且行为散落在代码里。

## WebFlux 栈的启动顺序陷阱

WebMVC 栈是**拉模型**：`RouterFunction.route()` 每次请求都读 `loader.current()`，路由加载器什么时候启动都行。

WebFlux 栈是**推模型**：`RouteDefinitionRepository.getRouteDefinitions()` 只在 SCC 重建路由表时被调。所以快照变了要发事件通知。

第一次实现时把 `loader.start()` 写在 `@Bean` 方法里，直接启动失败：

```text
UnsatisfiedDependencyException: Error creating bean 'snapshotRouteDefinitionRepository'
  → 'webfluxRouteLoader': Requested bean is currently in creation:
    Is there an unresolvable circular reference?
```

链条是：

```text
webfluxRouteLoader (@Bean 方法执行中)
  → loader.start()              同步加载路由
  → 发布 RefreshRoutesEvent
  → CachingRouteLocator 响应，去取路由
  → RouteDefinitionRepository
  → 依赖 webfluxRouteLoader（正在创建！）
```

**修法：`@Bean` 里只构造不启动，改用 `SmartLifecycle`**

```java
@Bean
public RouteLoader webfluxRouteLoader(...) {
    RouteLoader loader = new RouteLoader(...);
    loader.addListener(snapshot -> refresh(publisher, snapshot));
    // 不调 start()
    return loader;
}

@Bean
public SmartLifecycle routeLoaderLifecycle(RouteLoader loader) {
    return new SmartLifecycle() {
        public void start() {
            loader.start();     // ← 所有单例创建完之后才跑
            this.running = true;
        }
        // ...
    };
}
```

`SmartLifecycle.start()` 在容器刷新末尾调用，那时 `routeLoader` 已注册完成，刷新事件的连锁依赖不会再撞上循环。

**这不是"绕过去"，而是正确的时机**：路由加载需要整个容器就绪——SCC 的 `CachingRouteLocator`、`GatewayFilterFactory` 都得在。硬要在 `@Bean` 阶段完成，就是跟框架的生命周期对着干。

## 模块职责速查

| 模块 | 该放什么 | 不该放什么 |
|---|---|---|
| `core` | 路由模型、SPI、`RouteLoader`、错误码 | 任何框架类型 |
| `spring-webmvc` | `DynamicRouteFunction`、`HandlerFilterFunction` 实现 | 具体的 `RouteSource` |
| `spring-webflux` | `SnapshotRouteDefinitionRepository`、`GatewayFilter` 实现 | 具体的 `RouteSource` |
| `route-*` | 一个 `RouteSource` 实现 + 自动配置 | 过滤器、路由模型 |
| 组合 starter | 只有 pom，聚合栈 + 介质 | 任何代码 |

## 相关文档

- [ROUTING.md](ROUTING.md) — 路由模型与两套过滤器编织
- [SOURCES.md](SOURCES.md) — 三种介质与组合 starter
- [SECURITY.md](SECURITY.md) — 认证与身份注入
- [DESIGN.md](DESIGN.md) — 决策记录
