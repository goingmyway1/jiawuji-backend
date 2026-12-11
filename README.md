# 家物记后台 · 启动说明

家庭物品管理小程序的服务端，Spring Boot 4.2 + JDK 25 + MySQL 8 + Redis 7，数据访问使用 Spring JDBC（JdbcTemplate），数据库版本由 Flyway 自动管理。

## 1. 环境要求

| 依赖 | 版本 / 说明 |
| --- | --- |
| JDK | 25（`pom.xml` 中 `java.version=25`，低版本无法编译） |
| Maven | 无需单独安装，项目内置 Maven Wrapper（`./mvnw`） |
| Docker | 用于启动 MySQL 与 Redis（或使用本机已装实例） |
| MySQL | 8.0，库名 `jiawuji`，默认端口 3306 |
| Redis | 7，默认端口 6379 |

## 2. 启动依赖服务

项目根目录已提供 `docker-compose.yml`：

```bash
docker compose up -d
```

启动后：

- MySQL：`127.0.0.1:3306`，账号 `root`，密码 `jiawuji`，数据库 `jiawuji`（首次启动由 `MYSQL_DATABASE` 自动创建）
- Redis：`127.0.0.1:6379`

确认容器状态：

```bash
docker compose ps
docker compose logs -f mysql   # 等待 "ready for connections"
```

## 3. 配置说明

默认配置见 `src/main/resources/application.yml`，全部可通过环境变量覆盖：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DB_HOST` | `127.0.0.1` | MySQL 地址 |
| `DB_PORT` | `3306` | MySQL 端口 |
| `DB_NAME` | `jiawuji` | 数据库名 |
| `DB_USER` | `root` | 数据库账号 |
| `DB_PASSWORD` | `jiawuji` | 数据库密码 |
| `REDIS_HOST` | `127.0.0.1` | Redis 地址 |
| `REDIS_PORT` | `6379` | Redis 端口 |
| `JWT_SECRET` | 开发占位值 | 生产必须替换为 32 字节以上随机串 |
| `WX_APP_ID` | 空 | 微信小程序 AppID |
| `WX_APP_SECRET` | 空 | 微信小程序 AppSecret |
| `WX_TEMPLATE_STOCK` | 空 | 微信订阅消息模板 ID（库存预警） |
| `WX_TEMPLATE_EXPIRY` | 空 | 微信订阅消息模板 ID（临期预警） |
| `WX_TEMPLATE_FAMILY` | 空 | 微信订阅消息模板 ID（家庭动态） |

数据库表结构不需要手工执行：应用启动时 Flyway 会自动执行 `classpath:db/migration` 下的迁移脚本（当前为 `V1__init.sql`，共 16 张表）。

## 4. 构建

```bash
# 仅打包，跳过测试
./mvnw -B -Dmaven.test.skip=true package
```

产物：`target/jiawuji-backend-0.0.1-SNAPSHOT.jar`

需要跑测试时：

```bash
./mvnw test
```

## 5. 启动应用

### 5.1 本地开发（推荐）

本地没有真实微信环境，使用 `dev` profile，登录会走 `DevWxClient` 假登录（任意 code 映射为固定 openid）：

```bash
# 方式一：直接运行 jar
java -jar target/jiawuji-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=dev

# 方式二：Maven 插件运行
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

默认端口 `8080`，如需改端口：

```bash
java -jar target/jiawuji-backend-0.0.1-SNAPSHOT.jar \
  --spring.profiles.active=dev --server.port=18081
```

### 5.2 生产/联调环境

去掉 `dev` profile，并配置真实的 `WX_APP_ID`、`WX_APP_SECRET`、`DB_*`、`REDIS_*`、`JWT_SECRET`：

```bash
export WX_APP_ID=xxx
export WX_APP_SECRET=xxx
export JWT_SECRET='至少32字节的随机密钥'
java -jar target/jiawuji-backend-0.0.1-SNAPSHOT.jar
```

> `dev` profile 只影响微信登录实现，不会改动数据库数据；但假登录生成的 openid 仅用于本地联调。

## 6. 启动验证

```bash
curl http://127.0.0.1:8080/actuator/health
# {"status":"UP"}
```

登录并创建家庭（dev）：

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"code":"local-dev"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')

curl -s -X POST http://127.0.0.1:8080/api/v1/families \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"我的家","iconKey":"house"}'
```

统一响应结构 `{code, message, data, traceId}`，`code=0` 表示成功；除 `/api/v1/auth/login` 外，接口都需要 `Authorization: Bearer <token>`。库存类写接口还需要请求头 `Idempotency-Key`（UUID）。

## 7. 常用命令

| 操作 | 命令 |
| --- | --- |
| 查看依赖服务日志 | `docker compose logs -f mysql` / `docker compose logs -f redis` |
| 停止依赖服务 | `docker compose stop` |
| 删除数据并重建（清库） | `docker compose down -v && docker compose up -d` |
| 查看 Flyway 迁移记录 | 连库查询 `flyway_schema_history` |
| 查看应用日志 | 前台启动时直接输出到控制台 |

## 8. 常见问题

1. **启动报 `Access denied` / 连接超时**：MySQL 尚未就绪或账号密码不一致，等待健康检查通过，或核对 `DB_*` 环境变量。
2. **启动报 `Schema validation failed`**：数据库中存在历史迁移与当前脚本不一致，本地可执行 `docker compose down -v` 清库后重启。
3. **`Unsupported class file major version`**：JDK 版本低于 25，请切换到 JDK 25 后重新构建。
4. **端口被占用**：通过 `--server.port=新端口` 启动，或释放 8080 端口。
5. **登录返回 401**：确认请求头为 `Authorization: Bearer <token>`；本地调试需带 `--spring.profiles.active=dev` 才能用假 code 登录。
