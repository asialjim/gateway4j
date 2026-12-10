# gateway4j 设计决策

---

## D1：为什么 core 不依赖任何介质

**替代方案**：core 里直接提供 Nacos 实现，其他介质作为可选模块。

**否掉的原因**：

1. **引入不需要的依赖** — 用 YAML 的项目凭什么 classpath 里多个 nacos-client
2. **升级耦合** — nacos-client 有 CVE 时，所有 gateway4j 使用者都得跟着升
3. **介质不止三个** — 还有 Consul、ZooKeeper、etcd、Apollo、自研配置中心。不可能全部内置

**现在的结构**：`RouteSource` 是 core 里唯一的介质相关接口，没有实现。三个介质 starter 是叶子模块，各自隔离。

**代价**：使用者至少要看一眼 `RouteSource` 的接口定义。但这本来就是他必须做的事——路由从哪来是他的部署决策。

---

## D2：为什么路由模型用不可变 record

**替代方案**：可变 POJO，热更新时逐字段赋值。

**否掉的原因**：

可变对象做热更新只有两条路：

```java
// ① 原地改 → 并发读会看到中间状态
route.setPath(...);
route.setService(...);       // 读到这两步之间的线程看到不一致的路由

// ② 加锁 → 每个请求都要拿锁
synchronized (routes) {
    for (Route r : routes) { ... }    // 网关每请求一次，锁竞争严重
}
```

**不可变 + 快照**解决这个：

```text
reload() 构建一个全新的 RouteSnapshot → AtomicReference.set()
读线程 AtomicReference.get() 拿到的要么是旧快照，要么是新快照，永远不会是半个
```

读无锁，写串行，代价是一次对象拷贝（路由数量级几千，微秒级）。

---

## D3：为什么 `reload()` 是全有或全无

参考实现是：

```java
clearRoutes();
for (RouteDef r : newRoutes) {
    RouteDefinition d = convert(r);
    if (d == null) continue;          // 跳过坏的
    save(d).block();
}
```

**问题**：第 500 条转换失败（`service` 为空），前 499 条生效，第 500 条之后消失，旧路由已清空。

**故障现象**：

```text
改了一条路由 → 另外 300 条路由对应的服务全部 404
配置文件看起来正常（那条坏路由也写得"正常"，只是 service 字段是空）
```

**现象和原因之间没有任何关联**，这种故障要排查几小时。

**现在的做法**：先构建完整的新快照，全部校验通过才替换。一条坏，全部不生效，报错指向具体那条。

**代价**：一条路由的配置错误会阻塞整次更新。但这是对的——配置错误应该阻塞，不应该"部分生效"。

---

## D4：为什么 `RouteSource.subscribe()` 返回 boolean

**替代方案 A**：`boolean isPushSupported()`——静态能力声明。

**问题**：配置中心"支持推送但当前没连上"是常态（启动时握手未完成、网络闪断重连中）。静态声明会说"支持"，但实际收不到通知，库不轮询 → 路由永远不更新。

**替代方案 B**：不返回，让库无条件轮询 + 推送。

**问题**：双份开销。Nacos 已经推了，还每分钟查一次数据库，没有意义。

**现在**：返回值表达"这次真的订上了没有"。

```java
// 介质实现可以这样
public boolean subscribe(RouteChangeCallback callback) {
    try {
        configService.addListener(...);
        return true;                    // 订上了，库不轮询
    } catch (Exception e) {
        reconnectLater();               // 后台重连
        return false;                   // 让库先轮询兜底
    }
}
```

后台重连成功后通过 callback 补一次通知，路由状态就同步了。

---

## D5：为什么轮询要加抖动

```text
10 个网关实例，interval = 60s，无抖动：
  00:00:00  10 个实例同时 SELECT
  00:01:00  10 个实例同时 SELECT
  → 数据库每秒被扫 10 次，其余 59 秒空闲
```

**加 ±20% 抖动**后，每个实例独立选 `[48s, 72s]`，请求自然散开。

这和 `cache4j` 给中央 TTL 加抖动是同一个道理：**避免同频共振**。多个实例同时启动、同样的间隔，会形成周期性的尖峰——平均 QPS 不高，但峰值扛不住。

**抖动比例选 0.2 的理由**：太小（0.05）散不开，太大（0.5）会让"最慢的实例"延迟显著增加。0.2 在两者之间。

---

## D6：为什么轮询失败要指数退避

```text
配置库挂了：
  无退避 → 10 个实例 × 每分钟 1 次 → 每分钟 10 次失败日志
  有退避 → 第 4 次后降到 5 分钟一次 → 日志量降到 1/25
```

**关键：期间旧快照照常服务。**

配置库挂了，网关不能跟着挂。路由是"变更频率极低"的数据，一份几分钟前的快照和最新的没有实质差别。

退避上限 5 分钟——再长的话，配置库恢复后要等太久才恢复同步。

---

## D7：为什么加解密只做 SPI 不做实现

**替代方案**：内置 AES-256-GCM 实现，开箱即用。

**否掉的原因**：

1. **算法是合规决策** — 金融行业可能要求国密 SM4，内置 AES 用不上
2. **密钥来源是部署决策** — KMS / Vault / 环境变量 / 硬件模块
3. **密钥轮换需要版本协商** — 新老密钥并存期间要能解两种
4. **已有的加密库不必重写** — `sensitive4j` 已经做了，用适配器接上就行

**现在的做法**：`RequestDecryptor` / `ResponseEncryptor` 是接口，库只提供"什么时候该解密"的时机。

**代价**：使用者至少写一个类。但加密这种安全敏感的东西，让使用者明确知道"我在用什么算法、密钥从哪来"是好事。

---

## D8：没配加解密器时不报错

**替代方案**：路由开了 `requestDecrypt: true` 但没有 `RequestDecryptor` Bean → 启动失败。

**否掉的原因**：

一个配置遗漏（漏引某个依赖、漏注册某个 Bean）会让整条业务线瘫痪。而且启动失败的信息是"缺少 Decryptor Bean"，和"支付回调收不到"之间的关联需要人想一下。

**现在的做法**：原样透传 + WARN 日志。

**降级后的表现**：业务侧解密失败（收到的是密文），错误信息直指"我期望的是明文"。这比网关 500 更好排查。

---

## D9：为什么身份头"先删再写"写进 Javadoc 而不只是文档

`IdentityInjector` 的接口注释里必须强调这条约束，因为它**不是可选的优化，是安全前提**。

不抹掉客户端传来的 `x-user-id`：

```text
客户端 → 网关（auth=false 的公开路由，网关不注入身份）
       → 下游服务读 x-user-id = 999（客户端伪造的）
       → 下游以为是网关认证过的身份
```

**匿名路由也要抹**。这是最容易漏的地方——"这条路由不需要认证，那我什么都不用做"是错的。

---

## D10：为什么认证在解密之前

**顺序反了的后果**：

```text
攻击者每秒发 10 万个畸形加密包（不需要合法令牌）
→ 网关先花 CPU 解密
→ 解密失败或成功才发现没认证
→ CPU 打满
```

**解密是算力密集操作，认证是查表/验签**。让未认证的请求消耗算力，就是一个不需要任何凭证的 DoS 面。

所以 `parseFilters` 里的顺序固定：

```java
if (auth) AuthFilter  else AnnoFilter      // 先
if (reqEnc) DecryptFilter                   // 后
```

**这个顺序不可配。** 让配置能调顺序，一定会有人在某个紧急需求下改反，然后忘记改回来。

---

## D11：为什么三个介质 starter 互斥而不是自动合并

**替代方案**：`CompositeRouteSource` 自动合并多个来源。

**否掉的原因**：合并策略没有普适答案。

```text
YAML 里有 user-service，数据库里也有 → 用哪个？
  - 后者覆盖前者（数据库优先）
  - 前者优先（本地兜底）
  - 报错（不允许重复）
  - 两条都生效（路由 id 冲突，SCC 行为未定义）
```

四种策略都有人需要。库选一个就是替使用者做决定，而且选错了很难改（已经有人在依赖这个行为）。

**现在的做法**：检测到多个 `RouteSource` 直接启动失败 + 明确提示"自己实现合并"。

**使用方需要合并时**：

```java
class CompositeRouteSource implements RouteSource {
    public List<RouteSpec> load() {
        Map<String, RouteSpec> merged = new LinkedHashMap<>();
        for (RouteSource s : delegates)
            for (RouteSpec r : s.load())
                merged.put(r.name(), r);      // 后覆盖前
        return List.copyOf(merged.values());
    }
}
```

十几行，策略清清楚楚写在代码里，不用猜库的默认行为。

---

## D12：为什么 jdbccache4j 用 cache4j 而不是直接 Redis

**替代方案**：直接注入 `RedisTemplate` 手写缓存逻辑。

**否掉的原因**：

要自己实现的东西：

- key 编码（namespace + key 的分隔、哈希标签）
- 本地缓存（不然每个请求都走 Redis）
- 本地副本的失效策略（改路由后怎么让本机知道）
- 跨节点一致性（N 个实例看到同一份路由）
- TTL 抖动（避免同时过期）

这些正是 `cache4j` 的全部内容。

**现在的做法**：`JdbcCache4jRouteSource` 只在 `load()` 里做三件事：

```java
long remote = cache.get(NS_VERSION);        // 读版本号（命中本地缓存 = 零网络）
if (remote == localVersion) return cached;  // 没变，直接用
return refresh();                           // 变了，查库 + 回填缓存
```

修改路由时 evict 两个 key，`cache4j` 的版本对账把变更传播到所有节点。

**这条依赖只存在于叶子模块。** `gateway4j-core`、`gateway4j-spring-webmvc`、`gateway4j-spring-webflux` 都不认识 `cache4j`——用 yaml 或 nacos 的项目，classpath 里没有它的影子。

---

## D13：为什么只用 `path` 不要 `prefix`

早期版本的 `RouteDef` 同时有 `prefix` 和 `path`，实际匹配模式是两者拼起来的（`pathPattern()` 方法里做的拼接）。

**问题**：

- 两个字段的语义模糊——`prefix: /api` + `path: /user/**` 和 `prefix: /api/user` + `path: /**` 效果相同
- 配置里看不出最终的匹配模式，要靠脑补
- 修改时容易只改一个

**现在**：只有完整的 `path`，`/api/user/**` 一眼就是最终模式。

**要分组**：用 `desc` 标注，或者在生成配置时自己拼。

---

## D14：为什么 `RouteSpec` 的校验放在构造器而不是 validator

```java
public RouteSpec {
    if (!path.startsWith("/"))
        throw new IllegalArgumentException("path 必须以 / 开头: " + path);
}
```

**替代方案**：`RouteValidator` 里统一校验，包括单条字段。

**否掉的原因**：

如果非法路由能被创建出来，那就有个窗口期——它可能被传到某个不经过 validator 的地方（测试代码直接 new、使用方的自定义逻辑）。

**构造器校验 = 非法状态不可表示。** 这样 `RouteLoader.reload()` 只需要 `catch IllegalArgumentException`，不需要"跳过坏路由"的逻辑——坏路由在进入集合之前就已经失败了。

`RouteValidator` 只处理**跨路由**的问题（name 重复），因为那需要看到整批。

---

## D15：`version` 单调递增有什么用

```java
public record RouteSnapshot(long version, Instant loadedAt, List<RouteSpec> routes, String sourceId) { }
```

三个用途：

1. **日志可追溯** — `[gateway]-路由-已加载 version=42 count=18 source=nacos:route.yaml`，排查时能确认"这个节点的路由是第几版"
2. **变更判断** — `RouteLoader` 可以比较版本决定是否通知（虽然当前实现是每次都通知）
3. **多实例对比** — 出问题时挨个节点打日志，版本号不一致说明推送没到达

**为什么不用时间戳当版本**：同一毫秒可能加载两次（配置快速变更），时间戳不能区分。

---

## D16：为什么同时支持 WebMVC 和 WebFlux

**这是两种真实的技术栈选择，不是"哪个更好"的问题。**

| | WebMVC | WebFlux |
|---|---|---|
| 已有技术栈 | Servlet / 阻塞库 | 响应式 / 非阻塞 |
| 能和 `web4j` 配合 | ✓ 直接复用 `Web4jAuthenticationFilter` | ✗ 要重写响应式认证 |
| 能和 `cache4j` 配合 | ✓ 请求路径上直接用 | ✗ 只能在后台线程用 |
| 编程模型 | 同步 | `Mono` / `Flux` |
| 适合 | 大多数团队 | 纯响应式技术栈、明确不用阻塞库 |

**只提供一个栈就是把一半用户挡在门外。**

- 只有 WebFlux：任何用 `web4j` / `cache4j` 的项目都用不了，而这两个是本工作区的核心库
- 只有 WebMVC：纯响应式技术栈的项目（可能用 R2DBC、WebClient）被迫引入 Servlet 栈

**代价要认**：

```text
① 两套适配层，每个过滤器写两遍
② 文档要按双栈组织，比单栈难读
③ 两条 CI 路径，测试要覆盖两套
```

**为什么值得**：`core` 已经解耦，两套适配层加起来的工作量比"重写 web4j/cache4j 成响应式"小一个数量级。

---

## D17：为什么介质不跟栈分叉

**看起来的诱惑**：既然栈分了两套，介质是不是也要分？`gateway4j-spring-webmvc-route-nacos` + `gateway4j-spring-webflux-route-nacos`？

**否掉的原因**：介质实现看不到任何框架类型。

```java
class NacosRouteSource implements RouteSource {
    @Override
    public List<RouteSpec> load() {
        String yaml = configService.getConfig(dataId, group, 3000);
        return YamlRouteParser.parse(yaml);       // 纯 JDK
    }
}
```

`RouteSource` 接口只依赖 `RouteSpec` 和 JDK 类型。`NacosRouteSource` 完全不知道调用它的是 WebMVC 还是 WebFlux。

**如果不分叉，模块数**：

```text
3 个介质 + 2 个栈适配 + 1 个 core = 6 个代码模块
```

**如果分叉**：

```text
6 个介质 + 2 个栈适配 + 1 个 core = 9 个代码模块，且 6 个介质模块内容完全相同
```

**所以介质只写一份，模块名不带 `spring-webmvc` / `spring-webflux` 前缀**——它跟栈没关系。

### 组合 starter 承担"配对"职责

用户需要的是"我要 WebMVC + Nacos"，不是"我要两个独立的模块"。所以提供 6 个组合 starter（纯 pom 聚合）：

```text
gateway4j-spring-cloud-starter-webmvc-nacos   →  webmvc-starter + route-nacos
gateway4j-spring-cloud-starter-webflux-nacos  →  webflux-starter + route-nacos
```

每个只有十几行 pom，没有代码。**用一行依赖换掉两个依赖的记忆负担。**

---

## D18：为什么基于 Java 25 而不是 Java 21

**虚拟线程 Java 21 就正式了**，为什么非要 25？

**因为 Java 21 的虚拟线程有个致命问题：`synchronized` 块会 pin 住载体线程。**

```text
Java 21：
  虚拟线程进入 synchronized → 阻塞时不能 unmount → 占死一个载体线程
  载体线程数 = CPU 核数（8 核机器就是 8 个）
  8 个线程卡在 synchronized 里 → 整个应用停摆

Java 24+（JEP 491 "Synchronize Virtual Threads without Pinning"）：
  synchronized 不再 pin，行为与 ReentrantLock 一致
```

**这不是理论问题。** 大量第三方库（包括 JDK 自己的一些部分）在内部用 `synchronized`。只要有一个调用链上撞到，整台网关就卡死——而且是那种"压力测试正常、生产环境偶发全站不可用"的故障。

**`cache4j` 内部有没有 `synchronized`？** 有。Java 21 上跑虚拟线程很危险，Java 25 上完全没问题。

**顺带的好处**：Java 25 是 LTS（2025 年 9 月），支持到 2030 年。Java 24 是非 LTS，只支持到 2026 年。

**代价**：使用者必须用 JDK 25 编译和运行。这个要求对其他库（都要求 17）更严格——但网关是新项目，不存在"存量应用升级"的负担。

---

## D19：为什么 `Authenticator` 是同步接口

**替代方案**：返回 `CompletableFuture<Optional<Principal>>`，让 WebFlux 和 WebMVC 都用同一个异步签名。

**否掉的原因**：`core` 不能依赖 Reactor，而 `CompletableFuture` 会强迫每个实现都想"该用哪个线程池"。

```java
// CompletableFuture 版：WebMVC 使用者也很困惑
CompletableFuture<Optional<Principal>> authenticate(Credential c) {
    return CompletableFuture.supplyAsync(() -> loadFromRedis(c.token()));
    // ↑ 用默认的 commonPool？
    // ↑ 还是 supplyAsync(..., someExecutor)？
    // ↑ 高 QPS 下 commonPool 打满会影响 JDK 内部所有使用它的地方
}

// 同步版：WebMVC 下直接写
Optional<Principal> authenticate(Credential c) {
    return loadFromRedis(c.token());       // 就这一行
}
```

```java
// 同步接口：实现者直接写阻塞代码
Optional<Principal> authenticate(Credential c) {
    return loadFromRedis(c.token());       // 就这一行
}

// CompletableFuture 版：每个实现都要想线程池
CompletableFuture<Optional<Principal>> authenticate(Credential c) {
    return CompletableFuture.supplyAsync(() -> loadFromRedis(c.token()));
    // ↑ 用默认的 commonPool？
    // ↑ 还是 supplyAsync(..., boundedElastic)？
    // ↑ 高 QPS 下 commonPool 打满会影响 JDK 内部所有使用它的地方
}
```

**虚拟线程下阻塞是廉价的**——阻塞时载体线程会自动 unmount，调度给其它虚拟线程。所以"包一层异步"不带来任何收益，只带来"该用哪个线程池"的困惑。

**WebFlux 栈怎么办**：适配层用静态方法包装，切到 `boundedElastic`：

```java
// gateway4j-spring-webflux 里的用法
Mono.fromFuture(Authenticator.async(authenticator, credential, boundedElastic))
```

`Authenticator.async(...)` 是 `core` 提供的静态方法，用 `CompletableFuture.supplyAsync` + 指定 executor。**同步实现的作者不需要知道 WebFlux 的存在。**

**如果 WebFlux 用户想用响应式客户端**：`gateway4j-spring-webflux` 里提供一个可选的 `ReactiveAuthenticator` 接口，适配层优先用它，没有就回落到同步接口 + `async()` 包装。

---

## D20：动态路由为什么不用 `RouterFunctions.Builder`

`GatewayRouterFunctions.route()` 返回 `RouterFunctions.Builder`，看起来很适合"加载路由 → 构建 RouterFunction"：

```java
RouterFunctions.Builder builder = GatewayRouterFunctions.route();
for (RouteSpec spec : snapshot.routes())
    builder.GET(spec.path(), handlerFor(spec));
return builder.build();
```

**问题**：`RouterFunction` 是**不可变函数**，`build()` 出来就固定了。而 Spring MVC 的 `RouterFunctionMapping` 在 `afterPropertiesSet()` 时把它拍平成映射表——**运行期换 Bean 不生效**。

所以热更新做不到。

**现在的做法**：实现一个可变的 `RouterFunction`：

```java
class DynamicRouteFunction implements RouterFunction<ServerResponse> {
    @Override
    public Optional<HandlerFunction<ServerResponse>> route(ServerRequest request) {
        RouteSnapshot snapshot = loader.current();     // 每次读最新快照
        for (RouteSpec spec : snapshot.routes()) { ... }
    }
}
```

**代价**：每次请求线性扫描路由列表。

**为什么可接受**：
- `PathPattern` 在 `RouteLoader` 加载时预编译，缓存进 `RoutePattern`
- 单次匹配纳秒级，几千条路由的全量遍历在微秒级
- 对比一次 Redis 查询（几百微秒），这个开销可以忽略

**如果路由真的到了几万条**：在 `RoutePattern` 里加前缀索引（按第一段路径分组），把全量扫描降到子集扫描。当前不做——没有实际场景需要，加了反而是过早优化。

---

## D21：为什么路径截断不做成独立过滤器

WebFlux 版的经典做法是 `StripPrefix` 过滤器：

```java
FilterDefinition strip = new FilterDefinition();
strip.setName("StripPrefix");
strip.addArg("parts", String.valueOf(parts));
```

**MVC 版里省掉了这一步**，在构造代理请求时直接改 URL：

```java
URI target = stripPrefix(request.uri(), spec.stripParts());
proxy.exchange(ProxyExchange.Request.builder(target).build());
```

**原因**：`HandlerFilterFunction` 拿到的是 `ServerRequest`，改 URL 需要重建整个对象。每加一层过滤器就多一次重建——而截断本来就是"最终构造代理请求"的一部分，没必要单独一层。

**顺带的好处**：`traceFilter` 记录的还是原始路径，`buildProxyRequest` 里才截断，排查时能同时看到"原始路径"和"转发路径"。

## 相关文档

- [ARCHITECTURE.md](ARCHITECTURE.md) — 分层、模块、依赖方向
- [ROUTING.md](ROUTING.md) — 路由模型与热更新语义
- [SOURCES.md](SOURCES.md) — 三种介质 starter
- [SECURITY.md](SECURITY.md) — 认证与身份注入
- [cache4j 的 DESIGN.md](../../cache4j/docs/DESIGN.md) — 两层缓存的决策
