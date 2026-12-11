# 认证与身份注入

> **SPI 是同步接口**，两套栈都能用。调用方式不同：
> - WebMVC + 虚拟线程：直接调用，阻塞会自动 unmount
> - WebFlux：用 `Authenticator.async(...)` 包一层，切到 `boundedElastic`

网关是**信任边界**：外面是不可信的客户端，里面是只认网关身份头的服务。这条边界上的每个细节都不能靠"应该没问题"。

## 三个 SPI

```java
/**
 * 凭证 → 主体。网关不关心你用什么令牌体系。
 *
 * <p>同步接口——网关跑在虚拟线程上，阻塞查询会自动 unmount 载体线程，
 * 不需要包成 CompletableFuture 或 Mono。
 */
public interface Authenticator {
    Optional<Principal> authenticate(Credential credential);
}

/** 主体 → 注入下游的可信身份头。 */
public interface IdentityInjector {
    Map<String, String> inject(Principal principal);
}

/** 请求体解密 / 响应体加密。 */
public interface RequestDecryptor {
    boolean supports(MediaTypeInfo contentType);
    byte[] decrypt(byte[] body) throws DecryptException;
}

public interface ResponseEncryptor {
    boolean supports(MediaTypeInfo contentType);
    byte[] encrypt(byte[] body) throws EncryptException;
}
```

**`gateway4j-core` 不认识任何具体的令牌格式。** 想用 `web4j` 的 `SessionToken`？写个桥：

```java
class Web4jAuthenticatorBridge implements Authenticator {

    private final Web4jAuthenticator delegate;      // 来自 web4j
    private final SessionStore<Web4jSession> store;

    @Override
    public Optional<Principal> authenticate(Credential c) {
        // 先验签（纯计算），过了才查会话
        if (!SessionTokenUtil.verifyToken(secret, c.token(), maxAge).isPresent())
            return Optional.empty();

        return store.get(...)
                .map(s -> new Principal(
                        s.getUserid(), s.getId(), s.getChlType(), s.getChlUserid(), Map.of()));
    }
}
```

---

## 硬约束一：身份头必须先删再写

### 头列表来自配置，不是硬编码

要抹哪些头由 `gateway.identity.headers` 决定，**两套栈共用同一份配置**：

```yaml
gateway:
  identity:
    headers:
      - x-user-id
      - x-session-id
      - x-timestamp
      - x-nonce
      - x-sign
```

**这个列表必须覆盖下游会读的所有身份头**——漏一个就是一个伪造入口。网关自己不知道下游读哪些头，所以这件事只能由使用方保证。

实现上，WebMVC 的 `AnnoFilter` / `AuthFilter` 和 WebFlux 的 `Gateway4jAnno` / `Gateway4jAuth` 都从这个配置读同一个列表。

```java
class DefaultIdentityInjector implements IdentityInjector {

    @Override
    public Map<String, String> inject(Principal p) {
        Map<String, String> headers = new LinkedHashMap<>();

        // ① 先抹掉客户端可能伪造的身份头（列表来自 gateway.identity.headers）
        for (String h : this.identityHeaders)
            headers.put(h, null);            // null = 让调用方删除该头

        // ② 再写入网关签过名的身份
        long ts = clock.millis();
        String nonce = randomNonce();
        String sign = signer.sign(p, ts, nonce);

        headers.put(X_USER_ID,    p.userid());
        headers.put(X_SESSION_ID, p.sessionId());
        headers.put(X_TIMESTAMP,  String.valueOf(ts));
        headers.put(X_NONCE,      nonce);
        headers.put(X_SIGN,       sign);

        return headers;
    }
}
```

### 为什么这条是硬约束

**不抹掉会怎样**：

```text
客户端发：  GET /api/user/me
            x-user-id: 999          ← 攻击者自己伪造的
            x-web4j-token: <自己的合法令牌>

网关：      验令牌 → 是 user 123 → 注入 x-user-id: 123 ？

如果注入时用的是 headers.set()，确实覆盖了。
但如果网关只处理了"有 token 就注入"，客户端伪造的头在某些路径上会漏过去
（比如 auth=false 的路由，网关根本不注入，但下游仍然读 x-user-id）。
```

**下游服务必须能无条件信任 `x-user-id`**——这是微服务架构的基本前提。做不到的话，每个服务都要自己验一遍令牌，网关就白做了。

### `null` 语义

`inject()` 返回 `Map<String, String>`，其中 `value == null` 表示**删除该头**。两套适配层的 `authFilter` 都按这个约定处理：

```java
headers.forEach((k, v) -> {
    if (v == null) request.getHeaders().remove(k);
    else request.getHeaders().set(k, v);
});
```

**先删再写的顺序在这个循环里是保证的**：`LinkedHashMap` 保留插入顺序，删除项排在写入项之前。

---

## 硬约束二：验签在前，查介质在后

```java
@Override
public Optional<Principal> authenticate(Credential c) {

    // ① 纯计算：HMAC 验签
    if (!verifySignature(c.token()))
        return Optional.empty();          // 伪造的令牌，Redis 一次都不碰

    // ② 验过了才查
    return loadSession(c.token());
}
```

### 为什么顺序不能反

网关是高 QPS 位置。如果先查 Redis 再验签：

```text
攻击者每秒发 10 万个伪造令牌
→ 网关每秒向 Redis 发起 10 万次查询
→ Redis 连接池打满
→ 正常用户的请求也查不到会话
→ 一次廉价的 DoS
```

验签是本地 HMAC 计算（微秒级），伪造令牌在这一步就被挡住，不产生任何外部调用。

**这条要求的实现责任在使用方**——`gateway4j-core` 的 `Authenticator` 接口签不了这个约束。但会写进 Javadoc：

```java
/**
 * 验证凭证并加载主体。
 *
 * <p><b>实现必须把签名校验放在介质查询之前</b>：伪造的凭证不应该消耗一次
 * Redis / 数据库查询。网关是高 QPS 位置，顺序反了就是廉价的 DoS 面。
 */
Optional<Principal> authenticate(Credential credential);
```

---

## 身份签名：为什么下游还要验一次

网关注入的 `x-user-id` 是可信的——**前提是请求真的来自网关**。

如果内网有其它服务能直接访问下游（绕过网关），那 `x-user-id` 就是可以随便伪造的。所以注入的内容带签名：

```text
x-user-id:    123
x-timestamp:  1733745600000
x-nonce:      a7f3c9e1
x-sign:       HMAC-SHA256(secret, user-id|session-id|timestamp|nonce)
```

下游用同一个 `secret` 验签，验不过就拒绝。

### 签名覆盖什么

```text
sign = HMAC(secret, userId + "|" + sessionId + "|" + timestamp + "|" + nonce)
```

| 字段 | 防什么 |
|---|---|
| `userId` | 改身份 |
| `sessionId` | 改会话 |
| `timestamp` | 重放（配合时间窗） |
| `nonce` | 同秒重放 |

**时间窗**默认 30 秒——内部调用是机器对机器，不需要人工操作的时间窗。

**`nonce` 的作用**：只签 `timestamp` 的话，同一秒内的两个请求签名相同，可以重放。加随机数后每个请求的签名唯一。

（严格的重放防护还需要下游记录已用的 nonce，`gateway4j` 不提供——那是下游的存储决策。）

---

## 加解密 SPI

库只提供时机，不提供算法。

### `RequestDecryptor`

```java
class AesCbcDecryptor implements RequestDecryptor {

    @Override
    public boolean supports(MediaTypeInfo contentType) {
        return contentType.subtype().contains("json");
    }

    @Override
    public byte[] decrypt(byte[] body) {
        // 你的算法、你的密钥来源
    }
}
```

### `ResponseEncryptor`

```java
class AesCbcEncryptor implements ResponseEncryptor {

    @Override
    public boolean supports(MediaTypeInfo contentType) {
        return contentType.subtype().contains("json");
    }

    @Override
    public byte[] encrypt(byte[] body) {
        // ...
    }
}
```

### 没配时的行为

路由开了 `requestDecrypt: true`，但容器里没有 `RequestDecryptor` Bean：

```text
过滤器链里仍然有 DecryptFilter
→ 找不到 supports() 返回 true 的解密器
→ 原样透传请求体
→ 打 WARN 日志
```

**不报错、不 500。** 理由：网关不该因为"没配解密器"让整条路由不可用——那样一个配置遗漏会导致整条业务线瘫痪。降级为"透传"时业务可能解密失败，但那是业务侧能看到的明确错误，比网关 500 好排查。

### 为什么库不做实现

- **算法是部署决策**：AES-256-GCM / SM4-CBC / ChaCha20，取决于合规要求
- **密钥来源是部署决策**：KMS / 环境变量 / 配置文件
- **密钥轮换是部署决策**：`gateway4j` 不知道你的密钥有几个版本

`sensitive4j` 已经做了加密这一层，想用的话写个适配器就行——但 `gateway4j` 不强制依赖它。

---

## 认证在解密之前

固定顺序，不可配：

```text
AuthFilter       ← 先确认身份
  DecryptFilter  ← 再处理内容
```

**反过来的后果**：任何人发一个畸形加密包过来，网关会先花 CPU 解密，再发现没认证。这是一个廉价的 DoS 面——不需要合法令牌就能消耗解密算力。

---

## 未认证请求不注入

`auth: false` 的路由走 `AnnoFilter`，它**只打日志，不注入身份头**。

```java
```java
// WebMVC —— identityHeaders 来自配置 gateway.identity.headers
HandlerFilterFunction<ServerResponse, ServerResponse> annoFilter =
        (request, next) -> {
            // 关键：抹掉客户端可能伪造的身份头，但不写入新的
            ServerRequest stripped = ServerRequest.from(request)
                    .headers(h -> identityHeaders.forEach(h::remove))
                    .build();
            return next.handle(stripped);
        };

// WebFlux
GatewayFilter annoFilter = (exchange, chain) -> {
    ServerHttpRequest stripped = exchange.getRequest().mutate()
            .headers(h -> identityHeaders.forEach(h::remove))
            .build();
    return chain.filter(exchange.mutate().request(stripped).build());
};
```
```

**匿名路由也要抹身份头。** 如果下游某个公开接口顺手读了 `x-user-id`（比如做统计），而网关没抹，客户端就能通过公开路由伪造身份。

这条和硬约束一是同一个原则的两个面：**下游看到身份头，就一定是网关写的**。

---

## 相关文档

- [ARCHITECTURE.md](ARCHITECTURE.md) — 分层与依赖方向
- [ROUTING.md](ROUTING.md) — 过滤器编织顺序
- [util4j 的 CRYPTO.md](../../util4j/docs/CRYPTO.md) — HMAC 与常量时间比较
- [web4j 的 SESSION.md](../../web4j/docs/SESSION.md) — SessionToken 的设计
