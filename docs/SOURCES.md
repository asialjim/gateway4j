# 路由来源（三种介质 × 两套栈）

> **介质与栈无关。** 同一个 `YamlRouteSource` 在 WebMVC 和 WebFlux 下是同一个类，一行都不用改——它只依赖 `RouteSource` 接口，看不到任何框架类型。
>
> `RouteSource.load()` 允许阻塞——`RouteLoader` 保证它跑在独立单线程 executor 上，不占请求线程。

## 两层选择：先选栈，再选介质

```text
栈（二选一）              介质（三选一）
gateway4j-spring-         gateway4j-route-yaml
  webmvc-starter     ×     gateway4j-route-nacos
gateway4j-spring-         gateway4j-route-jdbccache4j
  webflux-starter
```

两者正交：**3 × 2 = 6 种组合**，对应 6 个组合 starter。

### 组合 starter（一行引入）

| 栈 | YAML | Nacos | JDBC + cache4j |
|---|---|---|---|
| **WebMVC** | `gateway4j-spring-cloud-starter-webmvc-yaml` | `...-webmvc-nacos` | `...-webmvc-jdbccache4j` |
| **WebFlux** | `gateway4j-spring-cloud-starter-webflux-yaml` | `...-webflux-nacos` | `...-webflux-jdbccache4j` |

每个组合 starter 只有十几行 pom：

```xml
<!-- gateway4j-spring-cloud-starter-webmvc-nacos/pom.xml -->
<dependencies>
    <dependency>
        <groupId>com.asialjim.gateway4j</groupId>
        <artifactId>gateway4j-spring-webmvc-starter</artifactId>
    </dependency>
    <dependency>
        <groupId>com.asialjim.gateway4j</groupId>
        <artifactId>gateway4j-route-nacos</artifactId>
    </dependency>
</dependencies>
```

### 介质模块（三个，与栈无关）

| 模块 | 介质 | 推送 | 额外依赖 |
|---|---|---|---|
| `gateway4j-route-yaml` | 本地/远程 YAML | ✓ Spring 配置刷新 | 无 |
| `gateway4j-route-nacos` | Nacos 配置中心 | ✓ Nacos Listener | nacos-config |
| `gateway4j-route-jdbccache4j` | 数据库 + cache4j | ✗ 轮询 | jdbc + **cache4j** |

**只有 `route-jdbccache4j` 引入 `cache4j`。** yaml 和 nacos 的依赖树里没有它。

### 介质之间互斥，栈之间也互斥

```text
引两个介质 starter  →  启动失败：多个 RouteSource Bean
引两个栈 starter    →  启动失败：不能同时是 Servlet 和 Reactive 栈
```

两种情况都在启动时明确报错，不留排查余地。

---

## 共同契约

```java
public interface RouteSource {

    /** 拉一次全量路由。抛异常表示这次失败，旧快照保持不变。 */
    List<RouteSpec> load() throws RouteLoadException;

    /**
     * 订阅变更。
     *
     * @return true  订阅成功，库不再轮询
     *         false 不支持推送，库按 PollingPolicy 轮询 load()
     */
    default boolean subscribe(RouteChangeCallback callback) {
        return false;
    }

    /** 介质标识，用于日志与快照溯源 */
    String sourceId();
}
```

### 为什么 `subscribe()` 返回 boolean 而不是 `isPushSupported()`

有些介质"支持推送但当前没连上"——配置中心还没握手、连接正在重连。返回值表达的是**这次真的订上了没有**，比静态能力声明准确。

介质实现可以这样：连上了返回 `true`，连不上返回 `false` 让库兜底轮询，后台重连成功后通过 callback 补一次通知。

---

## ① YAML

### 配置

```yaml
gateway:
  routes:
    - name: user-service
      path: /api/user/**
      service: user-service
      stripParts: 2
      auth: true
```

### 实现

```java
@ConfigurationProperties("gateway")
public record GatewayProperties(List<RouteSpec> routes) { }
```

`YamlRouteSource.load()` 直接返回 `properties.routes()`。

`subscribe()` **返回 `true`**，靠 Spring 的 `EnvironmentChangeEvent`：

```java
@EventListener(EnvironmentChangeEvent.class)
void onEnvironmentChanged() {
    if (callback != null) callback.onChange();
}
```

YAML 文件本身变了需要重启，但 `EnvironmentChangeEvent` 会在这些情况触发：
- Spring Cloud Config Server 推送新配置
- Nacos / Consul 引入的远程配置片段变化
- `@RefreshScope` Bean 被 `/actuator/refresh` 刷新

**所以 YAML starter 在接入配置中心时也有热更新能力**，只是它不知道也不关心配置从哪来——那是 Spring `Environment` 的事。

### 适用场景

- 开发环境、演示
- 路由少且稳定（几条到几十条）
- 已经用 Spring Cloud Config 统一管配置

---

## ② Nacos

### 配置

```yaml
spring:
  cloud:
    nacos:
      config:
        server-addr: ${NACOS_URL}
        namespace: ${NACOS_NAMESPACE}
        group: ${NACOS_GROUP}
        username: ${NACOS_USERNAME}
        password: ${NACOS_PASSWORD}

gateway:
  nacos:
    data-id: route.yaml          # Nacos 里的配置 Data ID
    group: ${NACOS_GROUP}
    timeout-ms: 3000             # getConfig 的超时
```

Nacos 里的 `route.yaml` 内容与 YAML starter 的 `gateway.routes` 完全一致。

### 实现

```java
class NacosRouteSource implements RouteSource {

    private final ConfigService configService;

    @Override
    public List<RouteSpec> load() {
        String yaml = configService.getConfig(dataId, group, timeoutMs);
        if (StringUtils.isBlank(yaml))
            throw new RouteLoadException("Nacos 配置为空: " + dataId);
        return YamlRouteParser.parse(yaml);          // 与 YAML starter 共用解析器
    }

    @Override
    public boolean subscribe(RouteChangeCallback callback) {
        configService.addListener(dataId, group, new AbstractListener() {
            @Override public void receiveConfigInfo(String config) {
                callback.onChange();                  // 只是通知，内容不用传
            }
        });
        return true;
    }

    @Override
    public String sourceId() { return "nacos:" + group + "/" + dataId; }
}
```

### 为什么 `load()` 里重新拉一次

`receiveConfigInfo` 已经带着新的配置内容了，但**不用它**：

- 推送内容可能是空串（Nacos 在某些删除场景下）
- 推送的可能是 `null`（客户端版本差异）
- 从推送到现在，配置可能又变了一次

**推送只当"叫你去看"的信号**，真正的数据永远从 `load()` 拿。这样即使推送内容丢了、错了，最终状态也是对的。

### 适用场景

- 已经在用 Nacos 的项目（和参考项目的形态最接近）
- 需要"改配置立即生效"且路由变更频繁

---

## ③ JDBC + cache4j

### 问题

N 个网关实例，路由存在数据库。改了一条路由，怎么让所有节点知道？

**朴素做法**：每个节点每 60 秒 `SELECT * FROM gateway_route`。

```text
10 个节点 × 每分钟一次全表扫
路由表 500 条 → 每分钟 5000 行传输
其中 99.9% 的轮询结果是"没变"
```

### 用 cache4j 的做法

```text
每个节点每 30 秒读一次「路由版本号」
  ├─ 命中本地缓存   → 零网络开销
  ├─ 版本没变       → 什么都不做
  └─ 版本变了       → 从 cache4j 取整份路由（中央缓存有，不查库）

写入侧（管理接口）：
  UPDATE gateway_route
  → evict cache4j 的版本号
  → evict cache4j 的路由表
```

数据库压力降低一到两个数量级。

### 表结构

```sql
CREATE TABLE gateway_route (
    name              VARCHAR(128) NOT NULL PRIMARY KEY,
    path              VARCHAR(256) NOT NULL,
    service           VARCHAR(128) NOT NULL,
    strip_parts       INT          NOT NULL DEFAULT 0,
    auth              TINYINT(1)   NOT NULL DEFAULT 0,
    request_decrypt   TINYINT(1)   NOT NULL DEFAULT 0,
    response_encrypt  TINYINT(1)   NOT NULL DEFAULT 0,
    fallback          TINYINT(1)   NOT NULL DEFAULT 0,
    route_order       INT          NOT NULL DEFAULT 0,
    description       VARCHAR(256)          DEFAULT NULL,
    enabled           TINYINT(1)   NOT NULL DEFAULT 1,
    updated_at        DATETIME     NOT NULL
);
```

### 实现

```java
class JdbcCache4jRouteSource implements RouteSource {

    private static final String NS_VERSION = "gw:route:version";
    private static final String NS_TABLE   = "gw:route:table";

    private final GatewayRouteRepository repository;    // JDBC，使用方提供
    private final Cache4j                 cache;        // cache4j 的门面
    private volatile long localVersion = -1;

    @Override
    public List<RouteSpec> load() {
        long remote = cache.get(NS_VERSION, Long.class).orElse(0L);

        // 版本没变：直接用缓存里的路由表，不查库
        if (remote == localVersion) {
            RouteTable cached = cache.get(NS_TABLE, RouteTable.class).orElse(null);
            if (cached != null)
                return cached.routes();
        }

        // 版本变了或缓存空了：查库，回填
        List<RouteSpec> routes = repository.findAll();
        cache.put(NS_VERSION, remote);
        cache.put(NS_TABLE, new RouteTable(routes));
        this.localVersion = remote;
        return routes;
    }

    @Override
    public boolean subscribe(RouteChangeCallback callback) {
        return false;                    // 没有推送通道，走轮询
    }

    @Override
    public String sourceId() { return "db:gateway_route"; }
}
```

### 写入侧（不属于库）

```java
@Transactional
public void upsert(RouteSpec spec) {
    repository.save(spec);
    cache.evict(NS_VERSION);         // 版本号失效 → 所有节点下次轮询发现变化
    cache.evict(NS_TABLE);           // 路由表失效 → 强制重新查库
}
```

**两处 evict 都要做**：
- `NS_VERSION` 失效让所有节点的本地副本在对账时发现版本不一致
- `NS_TABLE` 失效让持有旧表的节点重新查库

只 evict 版本号不够：节点可能读到新的版本号但拿到旧表（本地副本还没对账）。

### 轮询间隔

这个介质默认 **30 秒**（其他介质 60 秒），因为它读的是缓存不是数据库，成本低。

```yaml
gateway:
  polling:
    interval: 30s
```

### 为什么用 cache4j 而不是直接 Redis

`cache4j` 提供的是**两层缓存 + 版本对账**：

- 本地缓存挡住绝大多数读（零网络）
- 中央缓存保证跨节点一致
- 版本对账让"改了一条路由"传播到所有节点，而不需要 MQ 广播

直接 `RedisTemplate` 手写也能做，但 key 编码、TTL 抖动、本地副本失效策略全要自己实现一遍——那正是 `cache4j` 存在的意义。

### 适用场景

- 路由需要"管理后台增删改"
- 网关实例多（≥ 3），数据库压力敏感
- 已经在用 `cache4j`

---

## 互斥检测

### 介质互斥

```java
// gateway4j-spring-webmvc-starter / -webflux-starter 里都有
@Bean
public RouteSourceConflictChecker routeSourceConflictChecker(List<RouteSource> sources) {
    if (sources.size() > 1)
        throw new IllegalStateException("""
                同时存在多个 RouteSource: %s
                gateway4j 的介质 starter 是互斥的，只能引一个。
                如果确实需要组合多种来源，请自己实现一个 RouteSource 合并它们。
                """.formatted(names));
    return new RouteSourceConflictChecker(sources.get(0));
}
```

**为什么不自动合并**：合并策略（覆盖？追加？优先级？）没有普适答案。想"YAML 打底 + 数据库覆盖"？自己写：

```java
class CompositeRouteSource implements RouteSource {
    private final List<RouteSource> delegates;

    @Override
    public List<RouteSpec> load() {
        Map<String, RouteSpec> merged = new LinkedHashMap<>();
        for (RouteSource s : delegates)
            for (RouteSpec r : s.load())
                merged.put(r.name(), r);        // 后面的覆盖前面的
        return List.copyOf(merged.values());
    }
}
```

十几行，比库提供一个"灵活的合并器"清楚得多。

### 栈互斥

```java
// webmvc-starter
@Bean
@ConditionalOnClass(name = "org.springframework.web.reactive.DispatcherHandler")
public StackConflictFailure failOnReactiveClasspath() {
    throw new IllegalStateException(
            "classpath 上同时存在 spring-webmvc 和 spring-webflux 的 Gateway starter。"
            + "一个应用只能用一套：引了 gateway4j-spring-webmvc-starter 就不要引 webflux 版。");
}
```

**一个 Spring Boot 应用不可能同时是 Servlet 和 Reactive 栈**——Spring Boot 自己也会检测并报错。`gateway4j` 提前报，错误信息更具体（指向具体是哪两个 starter）。

## 自己实现 RouteSource

```java
@Component
public class MyRouteSource implements RouteSource {

    @Override
    public List<RouteSpec> load() {
        return myConfigRepo.findAll();
    }

    @Override
    public boolean subscribe(RouteChangeCallback callback) {
        myConfigRepo.onChange(callback::onChange);
        return true;
    }

    @Override
    public String sourceId() {
        return "my-config";
    }
}
```

starter 检测到已有的 `RouteSource` Bean 就不再注册默认的（`@ConditionalOnMissingBean`）。

## 轮询策略

只有 `subscribe()` 返回 `false` 的介质会轮询。

```java
public record PollingPolicy(
        Duration interval,        // 默认 60s（jdbccache4j 为 30s）
        Duration jitterRatio,     // 默认 0.2
        Duration maxBackoff,      // 默认 5min
        int      failureAlarmAt   // 默认 5
) { }
```

### 为什么要有抖动

```text
无抖动：10 个实例同一秒查库，其余 59 秒空闲
有抖动：每个实例独立选 [48s, 72s]，请求自然散开
```

和 `cache4j` 给中央 TTL 加抖动是同一个道理——避免同频共振。

### 失败退避

```text
第 1 次失败 → 等 60s
第 2 次失败 → 等 120s
第 3 次失败 → 等 240s
第 4 次以后 → 等 300s（封顶）
任一次成功 → 立即回到 interval
```

**期间旧快照照常服务**——配置库挂了，网关不能跟着挂。

## 配置总览

```yaml
gateway:
  # 轮询（只对不支持推送的介质生效）
  polling:
    interval: 60s
    jitter-ratio: 0.2
    max-backoff: 5m
    failure-alarm-at: 5

  # YAML starter
  routes:
    - name: ...
      path: ...

  # Nacos starter
  nacos:
    data-id: route.yaml
    group: DEFAULT_GROUP
    timeout-ms: 3000
```

## 相关文档

- [ARCHITECTURE.md](ARCHITECTURE.md) — 分层与依赖方向
- [ROUTING.md](ROUTING.md) — 路由模型与热更新语义
- [cache4j 文档](../../cache4j/docs/) — 两层缓存的设计
