# 星能充后端

本工程使用 JDK 8、Maven 3.9.x、Spring Boot 2.7.18 和 MySQL 8。父工程统一管理两个可独立启动的服务。当前实现范围和验证记录见 [后端开发进度](docs/后端开发进度.md)。

| 模块 | 默认端口 | 当前职责 |
| --- | ---: | --- |
| `star-charge-server` | 8080 | 对外业务 API，持有业务数据库和 Flyway 迁移。首个接口供车主浏览公开站点。 |
| `star-charge-device` | 8081 | 独立进程及健康检查。后续负责设备会话、MQTT 和指令回执。 |

## 构建和启动

以下命令在 `backend/` 目录执行。先运行 `mvn -version` 确认 Maven 使用 Java 1.8。macOS 可执行 `export JAVA_HOME=$(/usr/libexec/java_home -v 1.8)` 并将 `$JAVA_HOME/bin` 放到 `PATH` 首位。构建时业务服务集成测试使用 H2 的 MySQL 兼容模式，随测试执行正式 V1 迁移。

```sh
mvn clean verify
```

准备 MySQL 8 实例，使用有建库权限的账号执行以下命令。

```sh
mysql -u root -p < sql/00_create_database.sql
```

本机开发可在 MySQL 8.0.18 及以上版本运行以下账号脚本。首次创建时 MySQL 会返回随机密码，既有账号保留其密码。远程数据库可使用已获授权的业务账号。

```sh
mysql -u root -p < sql/01_create_local_user.sql
```

设置 `DB_USER` 后，在 `read` 命令等待输入时粘贴数据库密码并回车。分别在两个终端运行对应服务。

```sh
export DB_USER=star_charge
read -rs DB_PASSWORD
export DB_PASSWORD
java -jar star-charge-server/target/star-charge-server-0.1.0-SNAPSHOT.jar
```

```sh
java -jar star-charge-device/target/star-charge-device-0.1.0-SNAPSHOT.jar
```

业务服务默认连接 `localhost:3306/star_charge`，可用 `DB_URL` 覆盖完整 JDBC URL。服务端口分别通过 `SERVER_PORT` 和 `DEVICE_PORT` 配置。设备服务当前可单独启动。

## SQL 与数据关系

```mermaid
erDiagram
    operator_tenant ||--o{ charge_station : owns
    operator_tenant {
        BIGINT id PK
        VARCHAR tenant_code UK
        VARCHAR name
        BOOLEAN enabled
    }
    charge_station {
        BIGINT id PK
        BIGINT tenant_id FK
        VARCHAR station_code
        VARCHAR name
        VARCHAR city
        VARCHAR address
        BOOLEAN published
    }
```

一个运营商拥有多个站点。站点编号在同一运营商内唯一，站点 ID 在全平台唯一。外键保证站点归属有效，公开目录只返回已启用运营商旗下的已发布站点。

- [建库 SQL](sql/00_create_database.sql) 可重复执行。
- [V1 业务迁移](star-charge-server/src/main/resources/db/migration/V1__operator_tenant_and_charge_station.sql) 创建运营商和站点表、外键、唯一约束及公开查询索引。业务服务启动时，Flyway 按版本执行迁移，并通过 `flyway_schema_history` 校验历史记录。后续版本在同一目录继续编号。
- [开发示例数据](sql/demo.sql) 包含两家运营商、两个公开站和一个未发布站。需要本地样例时，在服务首次启动完成后手动导入专用开发库。重复执行会保留已有记录。

```sh
mysql -u "$DB_USER" -p --default-character-set=utf8mb4 star_charge < sql/demo.sql
```

## 接口验收

```sh
curl -fsS 'http://localhost:8080/actuator/health'
curl -fsS 'http://localhost:8081/actuator/health'
curl -fsS 'http://localhost:8080/api/v1/stations?size=1'
```

`GET /api/v1/stations` 是公开只读接口。参数 `size` 默认 20，范围 1 至 100。`afterId` 默认 0，接受非负长整型。结果按站点 ID 升序排列。空库返回 HTTP 200 和空列表。导入示例数据后，第一页响应格式如下，实际 ID 由数据库分配。

```json
{
  "code": "OK",
  "message": "",
  "data": {
    "items": [
      {"id": "1", "name": "滨江示例站", "city": "杭州", "address": "滨江示例路 1 号"}
    ],
    "nextAfterId": "1"
  }
}
```

将 `nextAfterId` 作为下一次请求的 `afterId`，其值为 `null` 表示到达末页。ID 以字符串传输以保留长整型精度。参数非法返回 HTTP 400 和 `INVALID_PARAMETER`。

在 MySQL 8 验收时，连续启动业务服务两次，核对 `flyway_schema_history` 中 V1 成功记录只有一条。导入示例数据两次后，两个运营商应共保有三个示例站，其中只有两个可从公开接口查到。
