-- gateway4j 路由表（命名不是 schema.sql，避免和应用的初始化脚本冲突）
--
-- 使用方可以：
--   1. 直接用这份 DDL（在 spring.sql.init.schema-locations 里引）
--   2. 照着自己改（字段语义见 RouteSpec）
--   3. 完全自己设计，实现 GatewayRouteRepository 适配
--
-- 建表之后，往表里插一条路由就能生效：
--   INSERT INTO gateway_route (name, path, service, strip_parts, auth, updated_at)
--   VALUES ('user-service', '/api/user/**', 'user-service', 2, 1, NOW());
--   然后 evict cache4j 的版本号（见 JdbcCache4jRouteSource 的注释）

CREATE TABLE IF NOT EXISTS gateway_route
(
    name             VARCHAR(128) NOT NULL PRIMARY KEY COMMENT '唯一标识，也是下游路由 id',
    path             VARCHAR(256) NOT NULL COMMENT '路径模式，如 /api/user/**',
    service          VARCHAR(128) NOT NULL COMMENT '转发目标，不含协议时按服务发现',
    strip_parts      INT          NOT NULL DEFAULT 0 COMMENT '截断的路径段数',
    auth             TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否认证',
    request_decrypt  TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否解密请求体',
    response_encrypt TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否加密响应体',
    fallback         TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '转发失败是否有兜底',
    route_order      INT          NOT NULL DEFAULT 0 COMMENT '匹配优先级，小的先匹配',
    description      VARCHAR(256)          DEFAULT NULL COMMENT '备注',
    enabled          TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '关掉后该路由不生效',
    updated_at       DATETIME     NOT NULL COMMENT '最后修改时间'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'gateway4j 路由';
