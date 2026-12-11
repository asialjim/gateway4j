# gateway4j

> 基于 Spring Cloud Gateway 的**动态路由网关库**。**WebMVC 和 WebFlux 两套适配**，由你选；路由来源**不绑定任何介质**——Nacos、数据库、YAML，或者你自己写的，都可以。

`gateway4j` 是一个**库**，不是一个应用。它提供路由的模型、校验、热更新编排、过滤器编织，以及两套框架适配；至于"路由存在哪、怎么通知我变了、用哪套栈"，由你决定。

---

## 它解决什么问题

| 你本来会这么做 | 问题 |
|---|---|
| 把路由写死在 `application.yml` | 改一条路由要重启网关 |
| 用 `@RefreshScope` + 配置中心 | 能热更新，但绑定死了配置中心 |
| 写个 `RouteDefinitionRepository` 每次查库 | 每个请求都查库，或者定时全表扫 |
| 直接改 Spring Cloud Gateway 的路由表 | 中途失败会丢掉部分路由，请求 404 而配置看起来正常 |
| 网关自己解析 token 再透传 | 下游无法区分"网关验过的身份"和"客户端伪造的头" |

---

## 特性

**两套栈，一套核心** — `gateway4j-core` 零 Spring 依赖。`gateway4j-spring-webmvc` 和 `gateway4j-spring-webflux` 是两条平行的适配层，共用同一份路由模型和热更新编排。介质模块（YAML / Nacos / JDBC）与栈无关，两套都能用。

**路由热更新，语义是"全有或全无"** — `RouteLoader.reload()` 先构建新快照，全部校验通过才原子替换。任何一条路由非法，旧快照原样保留。

**不绑定介质** — `RouteSource` 是唯一要求你实现的接口。Nacos、MySQL、Redis、本地文件都行；`core` 不认识其中任何一个。

**推送优先，轮询兜底** — `subscribe()` 返回 `true` 表示介质支持推送，库不再轮询；`false` 则按可配置间隔轮询，自带抖峰和指数退避。

**过滤器按路由编织** — 每条路由自己决定要不要认证、要不要解请求体、要不要加响应体，而不是全局一刀切。

**身份注入防伪造** — 网关**先抹掉**客户端传来的身份头，再写入自己签过名的那份。

**加解密是 SPI，库不做实现** — 没配时原样透传，不会让整条路由不可用。

**虚拟线程友好** — WebMVC 栈跑在 Java 25 虚拟线程上（JEP 491 修了 `synchronized` pin 问题），阻塞代码写起来简单，`cache4j` 这类同步库可直接在请求路径用。

---

## 安装

**两步：先选栈，再选介质。**

### 第一步：选栈

| | WebMVC | WebFlux |
|---|---|---|
| 线程模型 | 每请求一个虚拟线程 | event loop |
| 能和 `web4j` / `cache4j` 一起用 | ✓ 直接复用 | ✗ 要响应式适配 |
| 编程模型 | 同步 | `Mono` / `Flux` |
| 路由匹配 | 线性遍历 pattern | 哈希表命中 |
| 适合 | 已有 Servlet 技术栈 | 纯响应式、无阻塞 |

### 第二步：选介质

| 介质 | 何时选 |
|---|---|
| **YAML** | 路由少且稳定，开发环境 |
| **Nacos** | 已在用 Nacos，需要推送 |
| **JDBC + cache4j** | 路由要走管理后台增删改，网关实例多 |

### 组合 starter（一行搞定）

**6 个组合 starter，纯 pom 聚合**，选一个引：

```xml
<!-- WebMVC + YAML -->
<dependency>
    <groupId>com.asialjim.gateway4j</groupId>
    <artifactId>gateway4j-spring-cloud-starter-webmvc-yaml</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>

<!-- WebMVC + Nacos -->
<dependency>
    <groupId>com.asialjim.gateway4j</groupId>
    <artifactId>gateway4j-spring-cloud-starter-webmvc-nacos</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>

<!-- WebMVC + JDBC/cache4j -->
<dependency>
    <groupId>com.asialjim.gateway4j</groupId>
    <artifactId>gateway4j-spring-cloud-starter-webmvc-jdbccache4j</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>

<!-- WebFlux + 三种介质同理 -->
<!-- gateway4j-spring-cloud-starter-webflux-yaml -->
<!-- gateway4j-spring-cloud-starter-webflux-nacos -->
<!-- gateway4j-spring-cloud-starter-webflux-jdbccache4j -->
```

### 不选组合 starter

也可以自己引两个：

```xml
<!-- 栈 -->
<dependency>
    <groupId>com.asialjim.gateway4j</groupId>
    <artifactId>gateway4j-spring-webmvc-starter</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>

<!-- 介质（三选一；都不引则自己实现 RouteSource） -->
<dependency>
    <groupId>com.asialjim.gateway4j</groupId>
    <artifactId>gateway4j-route-yaml</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

**只有 `route-jdbccache4j` 引入 `cache4j`。** yaml 和 nacos 的依赖树里没有它。

### 版本管理

```xml
<dependencyManagement>
    <dependencies>
        <!-- Spring Boot 4.2.0 + Spring Cloud Gateway 5.1.0 -->
        <dependency>
            <groupId>org.springframework.cloud</groupId>
            <artifactId>spring-cloud-dependencies</artifactId>
            <version>2026.0.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

`spring-cloud-dependencies:2026.0.0` 里已经锁定了 `spring-boot.version = 4.2.0`，所以 Gateway 的版本不用自己写。

---

## 快速开始

### WebMVC 栈（推荐）

```yaml
spring:
  threads:
    virtual:
      enabled: true          # ← 必配。不开的话每请求占一个平台线程

gateway:
  routes:
    - name: user-service
      path: /api/user/**
      service: user-service
      stripParts: 2
      auth: true
      desc: 用户中心

    - name: public-api
      path: /api/public/**
      service: public-service
      stripParts: 2
      auth: false
      desc: 公开接口
```

启动后：

```text
GET /api/user/123   → 认证通过 → 转发到 lb://user-service/123
GET /api/public/x   → 跳过认证 → 转发到 lb://public-service/x
```

**`service` 不含 `://` 时按服务发现处理**（自动补 `lb://`）。这条路径需要：

1. `spring-cloud-starter-loadbalancer` —— **`gateway4j` 已经带了**，不用你再引
2. **一个服务列表来源** —— Nacos Discovery / Eureka / Kubernetes，或者自己实现 `ServiceInstanceListSupplier`

`gateway4j` 只带客户端契约，不替你选注册中心。**没有注册中心时 `lb://` 会失败**，返回：

```json
{"success":false,"status":500,"code":"GW.ROUTE.LOAD.FAILED","message":"网关处理请求失败","data":null}
```

不想用服务发现就直接写全 URL：`service: http://user-service:8080`。

### WebFlux 栈

配置一样，只是依赖换了：

```xml
<dependency>
    <groupId>com.asialjim.gateway4j</groupId>
    <artifactId>gateway4j-spring-cloud-starter-webflux-yaml</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

**路由配置、`RouteSource` 实现、`Principal` 模型全部不用改。** 只有过滤器的内部实现不同——那是库的事。

### 自己实现 RouteSource

```java
@Component
public class MyRouteSource implements RouteSource {

    @Override
    public List<RouteSpec> load() {
        return myConfigRepo.findAll();       // 你的介质，你的逻辑
    }

    @Override
    public boolean subscribe(RouteChangeCallback callback) {
        myConfigRepo.onChange(callback::onChange);
        return true;                          // 能推送就返回 true，库不轮询
    }

    @Override
    public String sourceId() {
        return "my-config";
    }
}
```

**一个 Bean 就够了。** starter 检测到已有的 `RouteSource` 就不再注册默认的。

---

## 模块

### 代码模块（8 个）

| 模块 | 内容 | 依赖 |
|---|---|---|
| `gateway4j-core` | 路由模型、SPI、校验、`RouteLoader` | `standard4j` |
| `gateway4j-spring-webmvc` | `DynamicRouteFunction`、`HandlerFilterFunction` 实现 | core + `spring-cloud-starter-gateway-server-webmvc` |
| `gateway4j-spring-webmvc-starter` | WebMVC 自动配置 + 栈冲突检测 | 上一行 |
| `gateway4j-spring-webflux` | `SnapshotRouteDefinitionRepository`、`GatewayFilter` 实现 | core + `spring-cloud-starter-gateway-server-webflux` |
| `gateway4j-spring-webflux-starter` | WebFlux 自动配置 + 栈冲突检测 | 上一行 |
| `gateway4j-route-yaml` | `YamlRouteSource` | core |
| `gateway4j-route-nacos` | `NacosRouteSource` | core + nacos-client |
| `gateway4j-route-jdbccache4j` | `JdbcCache4jRouteSource` | core + jdbc + **cache4j** |

### 组合 starter（6 个，纯 pom）

```text
gateway4j-spring-cloud-starter-webmvc-yaml
gateway4j-spring-cloud-starter-webmvc-nacos
gateway4j-spring-cloud-starter-webmvc-jdbccache4j
gateway4j-spring-cloud-starter-webflux-yaml
gateway4j-spring-cloud-starter-webflux-nacos
gateway4j-spring-cloud-starter-webflux-jdbccache4j
```

每个只有十几行 pom，等价于「一个栈 starter + 一个介质模块」。

### 依赖图

```text
                    standard4j
                        ↑
                gateway4j-core          ← 零框架依赖
                   ↑         ↑
    gateway4j-spring-webmvc   gateway4j-spring-webflux
                   ↑         ↑
   gateway4j-route-yaml / -nacos / -jdbccache4j   ← 与栈无关，两边都能用
                   ↑
        6 个组合 starter（纯 pom）
```

**`core` 里没有 `RouteDefinition`、`RouterFunction`、`Mono`、`ServerRequest`。** 这是硬约束——一旦出现，`core` 就被某一套栈绑死了。

---

## 设计取向

**库不替你选栈，也不替你选介质。** 这是两个独立的决策，各有各的取舍。`core` 提供模型和编排，适配层和介质层都是可替换的。

**介质不跟栈分叉。** 路由从哪来跟"用 Servlet 还是 Reactive"毫无关系——`YamlRouteSource` 在 WebMVC 和 WebFlux 下是同一个类。

**全有或全无。** 路由热更新最怕"改了一半"。哪怕一万条里有一条非法，也应该保持原样、报错、让人去修。

**身份头先删再写。** 不是建议，是硬约束。不抹掉客户端传来的 `x-user-id`，整个身份体系就是假的。

**验签在前，查介质在后。** 网关是高 QPS 位置，伪造的令牌不该消耗一次 Redis 连接。

**加解密不做实现。** 用什么算法、密钥从哪来，都是你的决定。库只提供"什么时候该解密"的时机。

---

## 文档

| 文档 | 内容 |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 分层、双栈结构、依赖方向、`RouteLoader` 编排、线程模型 |
| [docs/ROUTING.md](docs/ROUTING.md) | 路由模型、两套过滤器编织、热更新语义 |
| [docs/SOURCES.md](docs/SOURCES.md) | 三种介质与 6 个组合 starter |
| [docs/SECURITY.md](docs/SECURITY.md) | 认证、身份注入、验签顺序 |
| [docs/DESIGN.md](docs/DESIGN.md) | 决策记录与取舍 |

---

## 构建

```bash
mvn test
```

---

## License

Apache License 2.0 — 见 [LICENSE](LICENSE)
