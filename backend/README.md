# 星能充后端

本工程使用 JDK 8、Maven 3.9.x 和 Spring Boot 2.7.18。本机开发使用已安装的 MySQL，本机已在 MySQL 9.7.1 完成前后端联调，并在目标系列 MySQL 8.4.9 原生实例验证订单升级与实时计量。IDEA 升级已有库、初始化平台管理员和启动两个前端的步骤见[本地开发指南](../README.md)。父工程统一管理两个可独立启动的服务。当前实现范围和验证记录见 [后端开发进度](docs/后端开发进度.md)。

| 模块 | 默认端口 | 当前职责 |
| --- | ---: | --- |
| `star-charge-server` | 8080 | 平台与运营商账号、运营商入驻、站点建档与授权、公开目录、设备与枪位建档、站点计费版本、车主账户、设备心跳验签、扫码查价、充电订单及会话恢复、计量采样与 WebSocket 订阅、分段账单、充电券、支付退款、车主钱包、会员套餐与购买续费、积分、成长值、个人等级与升级进度、运营商会员名单及消费统计、每日资金对账、财务报表、业务迁移和 OpenAPI。 |
| `star-charge-device` | 8081 | MQTT 心跳和计量转发、签名启停与查询指令下发，以及带持久化会话的设备模拟器。 |

## 构建和启动

以下命令在 `backend/` 目录执行。先运行 `mvn -version` 确认 Maven 使用 Java 1.8。macOS 可执行 `export JAVA_HOME=$(/usr/libexec/java_home -v 1.8)` 并将 `$JAVA_HOME/bin` 放到 `PATH` 首位。构建时业务服务集成测试使用 H2 的 MySQL 兼容模式执行正式 Flyway 迁移。

```sh
mvn clean verify
```

在全新本机 MySQL 环境中，使用有建库权限的账号执行以下命令。已有开发库可直接启动业务服务。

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
    charge_station ||--o{ charge_coupon_campaign : offers
    charge_coupon_campaign o|--o{ charge_owner_coupon : claimed_from
    charge_owner ||--o{ charge_owner_coupon : holds
    member_purchase ||--o{ member_point_entry : qualifies
    member_plan ||--o{ member_purchase : snapshots_gift_terms
    charge_station ||--o{ member_coupon_offer : scopes
    member_coupon_offer o|--o{ member_plan : offers
    member_coupon_offer o|--o{ member_purchase : freezes
    member_purchase o|--o| charge_owner_coupon : grants_once
    member_purchase o|--o| member_point_entry : gifts_once
    operator_tenant ||--o{ member_point_rule : configures
    operator_tenant ||--o{ member_level_version : publishes
    member_level_version ||--o{ member_level_definition : contains
    operator_tenant ||--o{ member_growth_rule : configures
    member_growth_rule ||--o{ member_growth_entry : fixes_rate
    payment_record ||--o{ member_growth_entry : scopes
    refund_record o|--o| member_growth_entry : reverses_once
    member_point_rule o|--o{ member_point_entry : applied_version
    payment_record o|--o| member_point_entry : earns
    refund_record o|--o| member_point_entry : reverses
    charge_station ||--o{ charge_device : hosts
    charge_device ||--o{ charge_gun : contains
    sys_admin ||--o{ sys_admin_tenant : joins
    operator_tenant ||--o{ sys_admin_tenant : authorizes
    sys_admin_tenant ||--o{ sys_admin_role : receives
    sys_role ||--o{ sys_admin_role : assigns
    sys_admin_tenant ||--o{ sys_admin_station : delegates
    charge_station ||--o{ sys_admin_station : scopes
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

一个运营商拥有多个站点。站点编号在同一运营商内唯一，站点 ID 在全平台唯一。外键保证站点归属有效，公开目录只返回已启用运营商旗下已发布且营业的站点。

V26 的成长值单独记账。`member_growth_rule` 按运营商追加立即生效的规则版本，未配置时不发放。`member_growth_entry` 固化原支付、订单、运营商和规则版本；正流水按支付单唯一，负流水按退款单唯一，车主取自原订单。仅从实际流水汇总余额，不回填历史实付，不修改积分、套餐、等级说明或财务金额。

V25 把会员等级说明独立于套餐、积分和购买单。`member_level_version` 以运营商和版本号为主键，保存请求号、发布时间和等级数；`member_level_definition` 按同一运营商、版本和顺序保存名称、成长值门槛和说明。整组条款与操作审计一起提交。最新版本为空表示撤回，不回退到旧说明；没有发布过的运营商没有默认等级，也不产生车主成长值。

站点领券活动固化运营商、站点、发行量和领取期限。车主券的来源为已结束订单的人工发券、同站点活动的自助领取，或 V24 起已付款的会员购买单。每位车主在每个活动最多领一张；券保存发放时的条款。三种来源共用原账单核销记录。

V20 不新增实体或改变关联：在活动和车主券上分别保存固定面额 `amount` 或支付百分比 `pay_percent`，二者必须且只能填写一个。活动领券复制条款到车主券。账单仍只关联一张已核销的券，记录的是实际抵扣金额，不是面额或百分比。

V21 的 `member_point_entry` 是追加式积分明细。每条记录归属于发分时生效的会员购买单，来源只能是一笔成功的充电实付（正积分）或一笔已入账退款（负积分）。两种业务单号分别唯一，支付、退款、车主和运营商沿原流水关联。余额按车主和运营商分别汇总明细，不保存第二份可被覆盖的余额。升级不追补历史实付，也不因会员到期抹去原有积分。

V22 的 `member_point_rule` 为每个运营商单独追加规则版本，保存每满 1 元所获积分、发布时间、生效时间和幂等请求号。对于充电实付或退款流水，`member_point_entry.rule_id` 引用原单的不可变版本，空引用表示系统默认规则（版本 0、每满 1 元得 1 分），不是“查询当前规则”；升级不改写 V21 的积分或余额。

V23 在套餐和购买单上分别保存 `gift_points`：前者由运营商配置，后者是下单时的快照，旧记录均为 0。开通、续费都以购买单首次确认实付为准，赠分和生效期限在同一事务记账。积分流水第三种来源 `gift_purchase_id` 在赠分时必须等于 `purchase_id`，且单独唯一；它与充电实付、退款互斥，不使用充电规则。三种来源共用流水 ID、分页游标及运营商余额。

V24 的 `member_coupon_offer` 保存不可变条款：运营商、适用站点及站名、券名、满减面额或支付比例、消费门槛、发券后有效天数。套餐可不关联条款；修改时创建新条款，不覆盖旧版本。购买单在下单时复制条款引用。实付入账时用这份快照发一张站点券，与续期、赠分同事务。唯一购买单号和复合外键约束车主、条款和站点；不占自领活动库存。旧套餐及购买单的引用为空，不补发。

- [建库 SQL](sql/00_create_database.sql) 可重复执行。
- [V1 业务迁移](star-charge-server/src/main/resources/db/migration/V1__operator_tenant_and_charge_station.sql) 创建运营商和站点表、外键、唯一约束及公开查询索引。业务服务启动时，Flyway 按版本执行迁移，并通过 `flyway_schema_history` 校验历史记录。后续版本在同一目录继续编号。
- [开发示例数据](sql/demo.sql) 包含两家运营商、两个公开站和一个未发布站。需要本地样例时，在服务首次启动完成后手动导入专用开发库。重复执行会保留已有记录。

```sh
mysql -u "$DB_USER" -p --default-character-set=utf8mb4 star_charge < sql/demo.sql
```

V5 用 `(tenant_id, station_id)` 复合外键校验设备的站点归属，每把枪通过 `device_id` 归属设备。设备编号全平台唯一，枪号在设备内唯一。二维码标识保存在 `charge_gun.qr_token`，编辑枪位资料后仍可用原码查询。登录后的设备管理操作使用当前账号的站点授权范围，并在写入时同时记录操作人和设备或枪号。[V5 迁移](star-charge-server/src/main/resources/db/migration/V5__device_and_gun_registry.sql)

需要预置设备时，先完成 V5，再在已导入 `demo.sql` 的专用开发库执行以下命令。它为演示运营商甲、乙各自的 S01 站创建一台设备和一把直流枪。重复导入保留已生成的二维码。[演示设备 SQL](sql/demo_equipment.sql)

```sh
mysql -u "$DB_USER" -p --default-character-set=utf8mb4 star_charge < sql/demo_equipment.sql
```

## 站点计费版本

V6 将草稿及发布版本写入 `charge_price_rule`，常规日及节假日的分时单价写入 `charge_price_period`。运营商管理员可编辑、删除草稿并发布版本，获配站长可查看。已发布版本按生效时刻切换，后台保留历史时段。每次写入与审计记录在同一事务提交。[V6 迁移](star-charge-server/src/main/resources/db/migration/V6__station_price_versions.sql)

后台接口前缀为 `/api/v1/admin/stations/{stationId}/price-rules`。`GET` 分页列出草稿和版本，`POST` 新建草稿，`GET /{ruleId}` 读取全部时段。编辑 `PUT /{ruleId}`、删除 `DELETE /{ruleId}`、发布 `POST /{ruleId}/publication` 均在查询参数传入所读草稿的 `revision`。并发修改或尝试更改已发布版本会返回 409。发布请求体 `{}` 表示立即启用。指定时间时可传 `{"effectiveAt":"2027-01-01T00:00:00"}`，时间按 `Asia/Shanghai` 解析。

匿名查询 `GET /api/v1/stations/{stationId}/current-price` 返回当前电费、服务费、时段和版本。扫码接口 `GET /api/v1/scan/guns/{token}` 的 `data.currentPrice` 使用同一套选价逻辑。公开站点尚无生效版本时，价格对象为 `null`，已配置的零元单价返回数字 `0`。[操作示例](../README.md#验证站点计费和查价)

## 设备心跳协议

已登记的设备由运营商管理员签发 32 字节随机密钥。MQTT 消息包含 `report` 字符串和 `signature` 字符串。设备对 UTF-8 的「设备编号、一个换行符、原始 report 字符串」用原始密钥做 HMAC-SHA256，并将签名编码为标准 Base64。网关以 `X-Device-Signature` 转发签名，以原始 report 为 JSON 请求体。`reportedAt` 使用 Unix 毫秒，`online` 为布尔，`guns` 为枪号到状态的映射，下线时传空对象。收取完整快照后，缺席的枪位标为 `UNKNOWN`。重复和乱序报告保持原状态。设备服务暂停期间积压的过期消息不能刷新在线时间。[设备模拟器操作步骤](../README.md#在本机联调设备模拟器与心跳)

## 设备告警管理

功能 V31 使用 [Flyway V28](star-charge-server/src/main/resources/db/migration/V28__device_alarms.sql) 新建 `device_alarm` 与 `device_alarm_record`，不回填历史告警。签名快照上报枪位 `FAULT` 生成严重告警；已上线设备主动下线或心跳超时生成警告，来源分别为 `DEVICE_REPORT` 和 `HEARTBEAT_TIMEOUT`。新建未上报的设备不告警，单独轮换密钥也不触发。恢复和复发按设备及枪位判定；缺报、`UNKNOWN` 或掉线不视为枪故障恢复。

使用后台令牌；所属运营商管理员及获授权的本站站长可读写。前缀为 `/api/v1/admin/stations/{stationId}/device-alarms`：

| 方法和子路径 | 说明 |
| --- | --- |
| `GET` | 按告警 ID 倒序；支持 `kind`（`OFFLINE`、`GUN_FAULT`、`START_TIMEOUT`、`STOP_TIMEOUT`、`START_REJECTED`、`CHARGE_FAULT`）、`state`（`OPEN`、`PROCESSING`、`CLOSED`）、`beforeId`、`size`。 |
| `GET /{alarmId}` | 查看 `alarm` 与按时间顺序保存的人工 `records`。设备类告警的 `recoveredAt` 是实际恢复的 Unix 毫秒，未确认时为 `null`。 |
| `POST /{alarmId}/actions` | `{"action":"PROCESS","note":"已通知维修"}`；也可用 `CLOSE` 直接关闭待处理告警或关闭处理中告警。说明必填，最多 500 字符；重复或不适用的流转返回 409。 |

V32 扩展原有接口，不增加路径。订单类告警返回 `orderNo`、`sessionId` 和 `commandId`，核实状态为 `PENDING`（待核实）、`STARTED`（供电）、`REJECTED`（确认未启动）、`ENDED`（会话已结束）或 `CONFIRMED`（已确认异常）。`verifiedAt` 是服务端接受核实证据的时间，采用 Unix 毫秒，不表示设备恢复。启动超时等待同一会话的有效启、拒、结束回执；停充超时等到同一会话已结束才核实，确认仍供电只会续期原停充指令。启动明确拒绝、原会话在故障枪位结束分别记录独立异常，不从自由文本推断故障。

[Flyway V29](star-charge-server/src/main/resources/db/migration/V29__charging_session_alarms.sql) 重建告警与记录表的约束并保留既有编号和记录，不回填已结束订单的历史异常。升级前备份数据库并停止旧版业务服务的写入。人工关闭不修改设备、枪或订单状态。没有权限的站点或其告警统一返回 404。本轮不推断过温、电压或电流异常。[操作指南](../README.md#查看和处理站点设备告警) · [OpenAPI](docs/openapi.json)

## 站点故障工单

V33 使用 [Flyway V30](star-charge-server/src/main/resources/db/migration/V30__station_fault_tickets.sql) 新建 `station_fault_ticket` 和 `station_fault_ticket_record`。一条告警只能创建一张工单，不自动给历史告警补单。告警详情新增可空的 `faultTicketId`。工单流转独立于告警恢复、枪位状态和充电订单核实。

前缀为 `/api/v1/admin/stations/{stationId}/fault-tickets`。使用后台令牌，限定所属运营商管理员和获本站授权的站长。非本站的告警、工单或处理人不可引用。

| 方法和子路径 | 说明 |
| --- | --- |
| `GET` | 按工单 ID 倒序；可传 `state`、`beforeId`、`size`，用 `nextBeforeId` 续页。 |
| `POST` | 传 `{"alarmId":"8","note":"检查枪位"}`；重复建单返回原工单，保留原说明。 |
| `GET /{ticketId}` | 返回 `ticket`、`records`、当前账号的 `availableActions` 及可选 `assignees`。 |
| `POST /{ticketId}/actions` | 传 `action`、`expectedRevision` 和非空 `note`，分派时还须传字符串 `assigneeId`。版本冲突或动作不适用返回 409。 |

新工单为 `OPEN`。`ASSIGN` 进入 `ASSIGNED`，处理期间可改派。只有当前处理人可 `SUBMIT` 进入 `AWAITING_ACCEPTANCE`；本站管理账号可 `RETURN` 退回原处理人或 `ACCEPT` 进入 `ACCEPTED`。每次操作的说明、经办人和时间同事务留痕。仓库 [OpenAPI](docs/openapi.json) 可导入 Apifox。[后台操作指南](../README.md#从设备告警创建故障工单)

## 站点运营统计

运营商管理员或获授权站长使用 `GET /api/v1/admin/stations/{stationId}/operations?from=2024-02-28&to=2024-03-01`，按北京时间查询含起止日的 1–31 个自然日。接口返回 `total` 区间汇总和升序 `days`，空白日补零。无权读取的站点返回 404。

| 指标 | 统计口径 |
| --- | --- |
| `createdOrders` | 按 `charge_order.created_ms` 计数，含未启动、待结算和已取消订单。 |
| `billedOrders`、`energyKwh` | 唯一账单的已核定电量，含零元账单，整笔按会话结束日归属；无结束时间或未出账不计。不是逐时实时电量。 |
| `paidAmount`、`refundedAmount`、`netAmount` | 本站成功充电支付和退款流水各按 `recorded_ms` 入账，净收款等于实收减成功退款，可以为负。不含会员、不使用渠道交易日或导入账单日期。 |
| `alarms`、`faultAlarms` | 所有告警按首次发生日计数，不因关单或恢复减少；故障告警是枪故障与故障停充的记录数，不是设备数。 |

`GET /api/v1/admin/stations/{stationId}/operations/export` 使用相同参数、授权和口径生成 XLSX「运营汇总 / 每日明细」，记录导出人、站点和日期范围。金额与电量在接口中用十进制字符串返回；Excel 中超过 15 位有效数字的值以文本保存以免丢精度。每次查询或导出按自身一致性快照读取，两次请求之间的数据变化可反映在导出中。

[Flyway V31](star-charge-server/src/main/resources/db/migration/V31__station_operations_indexes.sql) 只新增按站点、设备与时间组合的索引，不改历史记录，也不新建物化统计表。[操作指南](../README.md#查看站点运营统计) · [OpenAPI](docs/openapi.json)

## 运营工作台

V50 新增 `GET /api/v1/admin/operations-dashboard`，使用 `adminBearer`，必填 `from`、`to`（北京时间自然日，含起止日，最多 31 天）。运营商管理员看本运营商站点，站长看已分配站点；单独拥有平台角色不会扩大范围。没有授权站点时返回空排行、零总计及补零的每日数据。

`total` 和 `days` 复用站点运营统计口径：订单按创建日，已出账电量按会话结束日，实收和成功退款按本地入账日，告警按发生日。净收款为充电实收减成功退款，不含会员交易。`ranking` 按净收款降序，同额按站点编号升序，取前十，不影响总计。`equipment` 是查询时的快照，按有效心跳判断在线；维护可与在线或离线同时存在。接口只读，无 SQL 变更。[接口契约](docs/openapi.json)

## 运营商多站运营统计

运营商管理员使用 `GET /api/v1/admin/operators/{tenantId}/operations?from=2024-02-28&to=2024-03-01&metric=NET_AMOUNT&limit=20`。与单站口径一致，按北京时间查询含起止日的 1–31 个自然日。站长、未获该运营商管理员授权的账号访问返回 404。

- `stationCount` 和 `total` 包含运营商全部站点，包括未发布和零活动站点。`ranking` 只返回前 `limit` 名；不传默认 20，范围 1–100，不影响汇总。
- `metric` 支持 `NET_AMOUNT`（默认，净收款）、`PAID_AMOUNT`（本地实收）、`ENERGY_KWH`（已出账电量）、`CREATED_ORDERS`（创建订单数）及 `ALARMS`（新发告警数）。按指标降序，同值按站点编号数值升序。净收款允许负数；金额和电量以十进制字符串返回。
- 同前缀 `GET /export` 使用相同参数、权限和统计口径，生成「运营汇总 / 站点排行」XLSX，并记录导出人、运营商、日期、指标和条数。查询和导出各自读取一致快照。无 SQL 变更。

[操作指南](../README.md#查看运营商多站统计) · [OpenAPI](docs/openapi.json)

## 站点设备利用率

运营商管理员或获授权站长使用 `GET /api/v1/admin/stations/{stationId}/device-utilization?from=2024-02-28&to=2024-03-01`；未获本站授权返回 404。返回 `total` 站点汇总、`days` 每日数据、`devices` 逐设备汇总和 `asOfMs` 快照时刻（Unix 毫秒）。日期为北京时间，含起止日，最长 31 天。

| 字段 | 口径 |
| --- | --- |
| `capacityMs` | 查询窗口内各枪位已登记时长之和，含离线枪位；不计登记之前、快照之后的时间。`charge_gun.create_time` 按北京时间解释，部署时须确认写入该字段的 MySQL 会话时区为 `+08:00`，且历史数据采用同一时区。 |
| `occupiedMs` | 有开始时间的会话与该枪已登记区间的交集。未结束且仍占枪的会话算到快照或区间末尾（取较早者）；未知开始、无结束且不占枪、或结束早于开始的记录不计。按北京时间午夜切分，同枪重叠时间只计一次，不代表实际供电或在线。 |
| `utilizationPercent` | `occupiedMs / capacityMs × 100`，以两位小数的字符串返回，不带 `%`。无登记时长为 `null`，有登记但无占用为 `"0.00"`。汇总按时长加权，不取设备或日期百分比的平均数。 |

同前缀 `GET /export` 使用相同参数和权限，输出「站点汇总 / 每日利用率 / 设备明细」工作簿，记录操作人、站点和日期。各请求使用独立快照，重新导出时活跃会话可能增加。无 SQL 变更。[操作指南](../README.md#查看站点设备利用率) · [OpenAPI](docs/openapi.json)

## 站点峰谷时段分析

运营商管理员或获授权的本站站长使用 `GET /api/v1/admin/stations/{stationId}/tariff-analysis?from=2024-09-01&to=2024-09-03`，未获授权返回 404。按北京时间查询含起止日的 1–31 个会话结束日，返回 `total`、区间 `bands` 和每日 `days`；无数据也补齐峰、平、谷、未分类四个时段。

- 复用已出账的 `charge_order_detail`。按订单 `ended_ms` 归集，跨日会话的所有分段随会话归结束日，不对电量做时间比例插值；缺结束记录或无账单分段的订单不计。
- 时段以历史账单记录为准，非 `PEAK`、`FLAT`、`VALLEY` 的历史值单独归 `OTHER`。不按当前费率、节假日配置或支付状态重算。
- `segmentCount` 是分段数，不是订单数。`energyKwh` 是分段累计表底差，以三位小数的字符串返回；`electricityAmount`、`serviceAmount`、`grossAmount` 以七位小数的字符串返回，保留按单舍入前的历史金额，不含优惠、停车费、支付或退款。

同前缀 `GET /export` 使用相同参数和权限，生成「时段汇总 / 每日时段明细」工作簿并记录操作审计。Excel 超出 15 位有效数字的值以文本保全精度。查询与导出分别取一致快照，期间新增账单可能改变结果。**无 SQL 变更。** [操作指南](../README.md#查看站点峰谷时段分析) · [OpenAPI](docs/openapi.json)

## 站点优惠券使用分析

运营商管理员或获授权站长使用 `GET /api/v1/admin/stations/{stationId}/coupon-analysis?from=2024-03-02&to=2024-03-04`。未获本站授权返回 404；日期按北京时间，含起止日，范围为 1–31 天。返回区间 `total`、来源 `sources` 和每日 `days`，空白日和无数据来源补零。来源按券本身的记录识别：`MANUAL` 人工、`CAMPAIGN` 活动领取（含等级权益）、`MEMBERSHIP_GIFT` 套餐赠送，不依据活动当前设置重分历史。

| 字段 | 口径 |
| --- | --- |
| `issuedCount` | 区间内实际到账券数，按 `issued_ms`；活动配置量或未领库存不计。 |
| `redeemedCount` | 区间内出账核销券数，按 `used_ms`；允许券在区间前到账。 |
| `discountAmount` | 核销关联唯一账单的 `discount_amount` 合计，返回两位小数的元金额字符串。不是面额或实收；不关联支付退款流水，部分或全额退款都不冲减此前核销。 |
| `issuedRedeemedCount` / `issuedRedemptionPercent` | 本行到账券中，截至查询结束日末已核销的数量和百分比。每日行以当天到账为分母，仍统一统计到所选结束日。百分比保留两位、不带 `%`，无到账券时为 `null`。 |

同前缀 `GET /export` 导出「渠道汇总 / 每日明细」并留审计，重取同日期范围的数据快照。Flyway [V32](star-charge-server/src/main/resources/db/migration/V32__station_coupon_usage_analysis.sql)仅在 `charge_owner_coupon` 增加按站点加到账或核销时间的两个索引，不回填或重算历史数据。[操作指南](../README.md#查看站点优惠券使用分析) · [OpenAPI](docs/openapi.json)

## 运营商会员转化分析

运营商管理员使用 `GET /api/v1/admin/operators/{tenantId}/member-conversion?from=2024-02-29&to=2024-03-02`。站长或其他租户访问返回 404。查询包含起止日，最多 31 个北京时间自然日，返回 `total` 和补齐零值的 `days`。

| 字段 | 口径 |
| --- | --- |
| `firstPaidMembers` | 同一运营商中每位车主的首笔 `PAID` 购买，按 `recorded_ms`、购买单 ID 判定先后，再按付款确认日汇总。未下单充电的会员也可计入该指标。 |
| `renewalOrders` | 同一运营商的非首笔 `PAID` 购买单数，包含到期后再次购买；未支付、已关闭、成长等级变化均不计。 |
| `eligibleChargingOwners` | 在区间内有本运营商充电实付的车主，按区间内首笔 `payment_record.recorded_ms` 去重并归日。剔除该笔付款前已有本运营商付费会员记录的车主，不因后续充电退款撤销付款事件。 |
| `convertedChargingOwners`、`conversionPercent` | 上述车主中，在该笔充电付款的同一毫秒或之后、截至所选结束日末首次确认会员付款的人数，以及占符合条件车主数的比例。每日行仍归首笔充电付款日，不等于该日首次付费会员数。百分比四舍五入到两位、不带 `%`，没有分母为 `null`。 |

同前缀 `GET /export` 沿用同一租户权限、日期和统计口径，输出「转化汇总 / 每日明细」并记录导出审计。只复用现有付款数据，**无 SQL 变更**。[操作指南](../README.md#查看运营商会员转化分析) · [OpenAPI](docs/openapi.json)

## 运营商用户增长分析

运营商管理员使用 `GET /api/v1/admin/operators/{tenantId}/customer-growth?from=2024-02-29&to=2024-03-02`。站长或其他租户访问返回 404。按北京时间查询含起止日的 1–31 天，返回 `total` 和每日 `days`，缺失日期补零。

| 字段 | 口径 |
| --- | --- |
| `payingOwners` | 本运营商有已入账充电实付或已确认会员套餐实付的车主数。一个车主跨站点、跨日期和付费类型只计一次，按区间内首笔 `recorded_ms` 归日。每日行不是日活；相加等于区间去重人数。 |
| `firstTimeOwners` / `returningOwners` | 区间开始前在本运营商没有实付为首消费，有任一种实付为回访；其他租户的付款不影响分类，两类之和等于实付车主数。待付款订单、免付订单、单纯领券不计；后续充电退款不撤销历史实付事件。 |
| `newlyRegisteredFirstTimeOwners` | 首消费车主中在所选区间内注册的子集，仍按实付日归组；不是全平台注册数，不返回手机号或名单。`charge_owner.created_at` 是无时区的 `DATETIME`，须确认历史值及写入它的 MySQL 会话使用北京时间 `+08:00`。 |

同前缀 `GET /export` 生成「增长汇总 / 每日明细」工作簿并记录导出审计。复用原有数据与索引，**无 SQL 变更**。[操作指南](../README.md#查看运营商用户增长分析) · [OpenAPI](docs/openapi.json)

## 站点设备故障统计

运营商管理员和受本站授权的站长可查询 `GET /api/v1/admin/stations/{stationId}/fault-statistics?from=2024-02-29&to=2024-03-02`。区间含起止日，按北京时间统计 1–31 天。返回 `total`、按告警类型汇总的 `kinds` 和补零的每日 `days`；没有本站权限返回 404。

| 字段 | 口径 |
| --- | --- |
| `openedAlarms` | 按 `device_alarm.opened_ms` 计告警事件，不按设备去重，不受后续状态影响。 |
| `recoveredAlarms` | 仅对离线和枪故障按设备恢复证据 `recovered_ms` 计数。人工关闭、指令核实和工单验收都不计为设备恢复。 |
| `verifiedTimeouts` | 启动或停充超时被后续设备证据核实，按其核实记录时间 `recovered_ms` 计数。 |
| `acceptedTickets` | 按关联工单最终 `ACCEPT` 操作的 `recorded_ms` 计数，归属原告警类型；提交或退回不计。 |

每类事件按自身时间归档，期内恢复、核实或验收可属于期前告警。独立计数不是恢复率。同前缀 `GET /export` 生成「故障汇总 / 按类型汇总 / 每日明细」并保留导出审计。复用现有告警与工单数据，**无 SQL 变更**。[操作指南](../README.md#查看站点设备故障统计) · [OpenAPI](docs/openapi.json)

## 后台管理员管理

入口 `/api/v1/admin/operators/{tenantId}/admin-accounts` 仅面向本运营商管理员。成员列表不含凭据；运营商管理员、拥有平台授权的账号和多租户共用账号不能通过该入口修改。新建的账号固定为 `STATION_MANAGER`，仅授权所选本站点；此处不授予运营商或平台权限。对未获授权的租户、目标账号或站点返回 404。

| 操作 | 说明 |
| --- | --- |
| `GET` | 默认每页 50，按 ID 倒序，以 `nextBeforeId` 续页；用 `manageable` 标识可维护的站长。 |
| `POST` | 创建新站长账号并为其授予指定站点，提交 `stationId`、`username`、`password`、`reason`。 |
| `PUT /{adminId}` | 按 `username` 编辑登录名，保留角色和既有站点授权。 |
| `PUT /{adminId}/status` | 按 `enabled` 启用或停用；重复提交相同状态不新增审计。 |
| `PUT /{adminId}/password` | 重置 `password`，清除临时登录锁定，不改变启停状态。 |

变更需提供 `reason`，审计与变更同事务提交，不记录请求密码。Flyway [V33](star-charge-server/src/main/resources/db/migration/V33__admin_auth_version.sql)为 `sys_admin` 添加 `auth_version`，既有账号初始为 `0`。旧格式令牌仅在账号仍启用、版本为 `0` 并且令牌有效时可用；停用或重置密码后，旧令牌的后续请求被拒绝，重新启用也不会恢复。车主令牌逻辑不变。部署需先完成数据库迁移，并使所有业务实例使用新版鉴权后再开放账号维护，避免旧实例继续接受已撤销令牌。[OpenAPI](docs/openapi.json)

## 统一操作审计查询

V43 新增 `GET /api/v1/admin/operators/{tenantId}/operation-audit`。使用 `adminBearer`，仅本运营商管理员可查看。站长、其他租户管理员及无本租户运营商管理权限的平台账号返回 404。此接口只读 `sys_operation_log`，不包含登录、接口访问、异常或设备专用日志。

- `from`、`to` 必填（`YYYY-MM-DD`），按北京时间计，含起止日最多 31 天。`actorId`、`stationId`、`targetAdminId`、`operation` 可组合筛选；操作编码匹配日志中留存的编码。
- 按日志 ID 倒序，默认 `size=50`，可填 1–100。有下一页时，沿用筛选条件并将 `nextBeforeId` 传给 `beforeId`。
- 只返回归属本租户的关联身份和对象，不能用这些 ID 筛选跨租户数据。外部操作者或任一关联对象不可见时，操作说明也不返回。账号名是当前登录名，不是历史快照。

[Flyway V34](star-charge-server/src/main/resources/db/migration/V34__operation_audit_index.sql) 只增加 `(tenant_id, create_time)` 索引。既有 `create_time` 是无时区的 `DATETIME`，接口将其按 `+08:00` 解释和返回。上线前确认历史日志按北京时间存储，且写入日志的 MySQL 会话使用相同时间口径；如有混用，不应直接把历史值当成北京时间。[接口契约](docs/openapi.json) · [后台操作指南](../README.md#查询运营商操作审计)

## 运营商登录审计查询

V44 新增 `GET /api/v1/admin/operators/{tenantId}/login-audit`，使用 `adminBearer`，仅本运营商管理员可查。`from`、`to` 必填（`YYYY-MM-DD`），含起止日，最多 31 天；可组合使用 `adminId` 与 `success=true|false`。按日志 ID 倒序，`size` 默认 50，可填 1–100；有下一页时沿用筛选条件并传入 `beforeId=nextBeforeId`。

登录事务记录匹配到的后台账号编号、事件发生时的账号名和结果。只有当时唯一归属于一个运营商且不具备平台权限的账号，才记录可供该租户查询的归属。改名或调整授权不改变已写入的快照；未知账号、平台账号、共享账号及旧版本日志不进入租户查询。不记录密码、令牌或 IP，不改变原登录成功、失败和锁定行为。

[Flyway V35](star-charge-server/src/main/resources/db/migration/V35__operator_login_audit.sql) 新增可空 `admin_id`、`tenant_id`、归属约束和 `(tenant_id, create_time)` 索引，不回填。新版把事件时刻转换为北京时间后写入，响应包含 `+08:00`，不依赖数据库默认会话时区。先迁移，再升级全部业务实例；混合版本期间旧实例的事件仍留在原表，但不出现在租户查询中。[接口契约](docs/openapi.json) · [后台操作指南](../README.md#查询运营商登录审计)

## 运营商接口访问与异常日志

V45 新增 `GET /api/v1/admin/operators/{tenantId}/request-audit`，使用 `adminBearer`，仅本运营商管理员可查询。`from`、`to` 为北京时间日期，含起止日最多 31 天；可按 `method`、`status` 和 `errorsOnly=true` 筛选。默认每页 50 条，`size` 允许 1–100；按 ID 倒序，使用 `nextBeforeId` 续页。

- 只采集已认证的后台请求：运营商路由须通过运营商管理权限核验，站点路由须通过本站访问权限核验。归属根据请求进入控制器前的父资源授权确定，不代表子资源操作成功。无法归属、无权限的范围、审计读取、平台全局、H5、设备、支付通知及无匹配控制器的请求不纳入。
- 仅存租户、请求方法、注册路由模板、HTTP 状态、耗时、异常分类和北京时间。不存实际 URL、请求参数、请求/响应正文、请求头、令牌、IP、账号名或异常消息/堆栈。普通 4xx 不是服务端异常；5xx 记 `SERVER_ERROR`，未处理异常记 `UNHANDLED_EXCEPTION`，若未形成 5xx 响应则按 500 归类。日志数据库访问失败时，原请求不因审计失败而中断，日志可能缺失。
- [Flyway V36](star-charge-server/src/main/resources/db/migration/V36__operator_request_audit.sql) 新建 `sys_admin_request_log`，不回填历史。读取只返回最近 30 天；服务每分钟清理一批（最多 1000 条），积压时物理删除可能滞后。各业务实例升级后才会完整覆盖其符合条件的请求。[接口契约](docs/openapi.json) · [后台操作指南](../README.md#查询运营商接口访问与异常日志)

## 站点设备操作日志

V46 新增 `GET /api/v1/admin/stations/{stationId}/device-operation-logs`，使用 `adminBearer`。仅本运营商管理员及获授权站长可查；站点不存在或未授权均返回 `404`。`from`、`to` 为必填的北京时间日期，含起止日最多 31 天；可按 `action=START|STOP` 和完整 `deviceCode` 筛选。默认每页 50 条（范围 1–100），按请求时间、指令编号、操作类型倒序，续页保持筛选条件并将 `nextBefore` 原样传给 `before`。

- 启动使用订单创建时间，停止使用停充请求时间；设备编号和枪号取订单快照，停止沿用启动会话。日期仅筛选指令请求，相关回执可在这个区间之后收到。
- `dispatchCount` 是服务端登记下发的次数，含会话状态查询，不保证 MQTT 已送达；`acknowledged` 只表示已记录设备接收确认；`receiptCount` 是去重后的归档条数，含未知结果和未通过状态核对的回执。`stopCompletedAt` 独立显示已有的会话结束证据；没有证据时为空，并不说明设备当下仍在供电。
- 复用 V9/V11 的订单、启停指令和回执，不新增 SQL，不修改业务状态和协议，也不返回回执正文、回执哈希、车主标识、心跳密钥或二维码令牌。[接口契约](docs/openapi.json) · [后台操作指南](../README.md#查询站点设备操作日志)

## 站点设备运行历史

V47 新增 `GET /api/v1/admin/stations/{stationId}/devices/{deviceId}/runtime-history`，使用 `adminBearer`。仅本运营商管理员和获授权站长可读；设备必须属于路径指定站点，未授权、设备不匹配及不存在均返回 `404`。`from`、`to` 为北京时间自然日，含起止日最多 31 天。`group` 可选 `SESSION`、`METER`、`ALARM`；指定完整 `gunNo` 后不返回无枪号的整桩告警。

- 按事件时间倒序，时间相同时按固定事件类型和来源标识续页。`size` 默认 50（范围 1–100），将 `nextBefore` 原样传给 `before` 并保持筛选条件。跨日记录按各事件发生日分别查询，不要求会话起止或告警发生/恢复在同一天。
- 会话起止取订单已记录的事件时间；计量只显示有效采样和累计表读数、功率、电压、电流；告警以已记录的发生、恢复或超时核实为准。人工关闭不产生恢复事件，超时核实不代表硬件恢复，未采集时段不推断在线状态。
- 只读复用 V9/V10/V29 已有记录，不新增 SQL 或采集，不返回车主信息、枪二维码、计价小计、回执正文或告警处理备注。[接口契约](docs/openapi.json) · [后台操作指南](../README.md#查询站点设备运行历史)

## 设备维护模式

V48 新增 `PUT /api/v1/admin/stations/{stationId}/devices/{deviceId}/maintenance`，使用 `adminBearer`，提交 `{"enabled":true}` 开启或 `{"enabled":false}` 解除。仅本运营商管理员或本站获授权站长可操作。设备列表、详情及扫码响应新增 `maintenanceEnabled`，与 `connectionStatus` 和 `gunStatus` 独立。重复设置相同状态不重复记操作审计；变更记录 `DEVICE_MAINTENANCE_ENABLE` 或 `DEVICE_MAINTENANCE_DISABLE`，可按编码查询，记录包含操作人、站点和设备编号。

维护开启后，新建充电订单返回 `409 DEVICE_MAINTENANCE`。同一车主以原参数重试已建请求仍返回原单；已建的待启动和在充订单、心跳、计量、停充及核账不改。维护开关不用于断电或现场安全隔离。

[Flyway V37](star-charge-server/src/main/resources/db/migration/V37__device_maintenance.sql) 为 `charge_device` 新增默认关闭的开关，不改变旧设备的连接状态或枪位。多实例部署先迁移、再升级全部可接单实例，完成后再开放维护开关。[接口契约](docs/openapi.json)

## 后台充电订单查询与导出

V49 新增以下只读接口，均使用 `adminBearer`。列表、详情与导出只读当前账号获授权的站点；运营商管理员可读本运营商站点，站长须有对应站点授权，平台角色本身不授予订单明细权限。越权指定站点或订单返回 `404`。

| 接口 | 用法 |
| --- | --- |
| `GET /api/v1/admin/orders` | 必填 `from`、`to`（北京时间自然日，含起止日，按订单创建时间，最多 31 天）。可按 `stationId`、`ownerId`、`orderNo`、`state`、`paymentState` 筛选，订单号和车主编号为精确匹配。不指定站点查全部已授权站点。按订单内部 ID 倒序，下一页传 `nextBeforeId` 为 `beforeId`，`size` 默认 30、最多 100。 |
| `GET /api/v1/admin/orders/{orderNo}` | 读取订单快照、创建／启停时间、出账电量、应付与本地实收。不返回手机号、二维码令牌或渠道交易编号。 |
| `GET /api/v1/admin/orders/export` | 按相同筛选导出 Excel，不使用页游标。最多 2000 条，超出返回 `400 ORDER_EXPORT_LIMIT`，不截断。 |

支付状态与订单状态分别筛选：`UNBILLED` 未出账，`FREE` 零元账单，`UNPAID` 未付款且没有待确认支付单，`PENDING` 渠道待确认，`PAID` 已有本地入账记录。实收未扣退款；列表和详情用字符串传输金额和编号，避免精度丢失。未出账字段为空，不补零。本版无 SQL 变更。[接口契约](docs/openapi.json)

## 车主订单与设备启动协议

车主 Bearer 令牌可调用 `POST /api/v1/owners/orders`、`GET /api/v1/owners/orders` 和 `GET /api/v1/owners/orders/{orderNo}`。启动参数包括 `gunToken`、本次确认的 `requestId`（小写 UUID）、扫码页展示的 `versionNo`、`band`、`electricityRate`、`serviceRate`。网络重试沿用同一组参数。订单列表按 ID 倒序，用 `nextBeforeId` 作为下一页的 `beforeId`。V9 的 `charge_order.active_gun_id` 唯一约束保证一枪一次只受一笔订单占用。[建表 SQL](star-charge-server/src/main/resources/db/migration/V9__charging_order_start.sql)

业务服务从已提交的指令中选择一条放入心跳响应的 `data.command`，网关以 QoS 1、非保留消息发布到 `starcharge/devices/<设备编号>/commands`。下行正文包括 `payload` 和 `signature`，签名为对 `start-command`、设备编号、原始 payload 以换行符连接后的 UTF-8 字节计算 HMAC-SHA256，再以标准 Base64 编码。payload 包含 `action`、`deviceCode`、`gunNo`、`commandId`、`orderNo`、`sessionId` 和 `expiresAt`（Unix 毫秒）。设备应在执行前验证签名、目标、截止时间，持久保存同一指令的结果。`START` 可重发，`QUERY` 只查询既有会话。

在签名心跳中附上 `startReceipt`，带相同的 `commandId`、`orderNo`、`sessionId`、`gunNo` 和 `outcome`。`RECEIVED` 确认收到。`STARTED` 需要该枪在本次快照中正在供电，并附原始 `eventAt` 和非负 `meterKwh`。`REJECTED` 证明设备已终止这条指令且从未开始供电。`ENDED` 附本会话结束时间、原因及可取得的表读数。`REJECTED` 和 `ENDED` 的 `eventAt` 均取设备事件发生时刻。时钟使用 Unix 毫秒，重发保留事件原值。`UNKNOWN` 表示尚无确证，系统保留枪位，继续核对。[本机联调步骤](../README.md#在本机验证扫码启动充电)

## 车主主动停充与设备回执

车主使用原订单号调用 `POST /api/v1/owners/orders/{orderNo}/stop`，带车主 Bearer 令牌，请求体为空。本人已开始供电的订单可以请求停充。每笔订单只保存一条停充指令，同时提交或在结束后重发均返回同一订单。详情中的 `stopRequestedAt` 是首次请求时间，`stopAcknowledged` 表示设备确认收到本轮指令，`endedAt`、`endMeterKwh` 和 `reason` 记录实际结束结果。设备缺少最终表底时，`endMeterKwh` 为 `null`。[V11 迁移](star-charge-server/src/main/resources/db/migration/V11__charging_order_stop.sql)

网关在原指令主题下发 `STOP` 或 `QUERY_STOP`。签名输入为 `stop-command`、设备编号和原始 payload，以换行符连接。payload 增加 `startCommandId` 定位原启动记录，`commandId` 使用这笔订单独立的停充 UUID。设备核对订单号、原会话、枪号、指令签名和有效期。`QUERY_STOP` 只查询。设备将已接受的停充指令和最终断电证据持久化，相同指令重放同一结果。

设备在签名心跳中附 `stopReceipt`。`RECEIVED` 表示已收指令，订单保留枪位并继续接收供电采样。`STARTED` 须给出同一会话原始启动时间和起始读数，配合正在供电的枪位快照，可从待核实恢复停止中。核实后系统沿用停充指令 ID 并重新给出有效期，`DEVICE_STOP_TIMEOUT_SECONDS` 默认 60 秒。掉线、超时和状态冲突时优先查询。只有同一会话的 `ENDED` 及一致的在线枪位快照才会释放本单占用。设备主动或故障停充也可从原 `startReceipt` 回报结束。[本机联调步骤](../README.md#在本机验证车主主动停充)

## 实时充电计量协议

设备将每把正在供电的枪独立发布到 `starcharge/devices/<设备编号>/meter`，使用 QoS 1、非保留消息。外层字段为 `report` 和 `signature`。对 UTF-8 字节串 `meter\n<设备编号>\n<原始 report>` 计算 HMAC-SHA256，其中 `\n` 表示一个换行符，密钥沿用本设备心跳密钥。网关将原始 report 和 Base64 签名转发到 `POST /api/v1/device-events/{deviceCode}/meter`，签名放在 `X-Device-Signature`。采样独立于心跳，在线租约由心跳续期。

`report` 包含 `orderNo`、`sessionId`、`gunNo`、`sampledAt`（Unix 毫秒）、`meterKwh`（累计表读数）、`powerKw`、`voltageV` 和 `currentA`。设备在线、枪在供电、订单处于「充电中」或「停止中」且会话匹配时可入库。`data.disposition` 区分 `ACCEPTED`、`DUPLICATE`、`CONFLICT`（同一时间内容不同）、`OUT_OF_ORDER`、`INVALID_TIME`、`INACTIVE_SESSION` 和 `METER_ROLLBACK`。回退的原始读数存档，页面继续显示最后一次有效采样。[V10 迁移](star-charge-server/src/main/resources/db/migration/V10__charging_meter_samples.sql)

车主用 Bearer 令牌查询 `GET /api/v1/owners/orders/{orderNo}/meter`。`sampledAt` 为空表示尚无有效采样；`fresh` 表示本次读数是否仍可作为当前充电数据展示。`energyKwh` 取最新有效表读数与起始表读数之差。`estimatedAmount` 按订单费率快照计算，分别累计电费和服务费，展示时各自四舍五入到分，再相加。跨费率切换缺少分界读数或有表读数回退时，该值为空，原因见 `priceIssue`。

实时订阅路径为 `/ws/v1/owner-meter`。连接后 5 秒内发送首条 JSON 文本 `{"orderNo":"<订单号>","token":"<车主令牌>"}`。服务每秒核验令牌、账号状态及订单归属，向已授权订阅发送变化后的计量快照，空闲时约每 12 秒重发快照。帧为与 HTTP `data` 相同的 JSON 对象。令牌失效以 `4401` 关闭，订单不可访问以 `4404` 关闭。外部 HTTPS 部署使用同源 `wss`。车主页面同时支持重连和手动刷新。[H5 操作步骤](../README.md#查看实时充电计量)

## 分段结算和表计复核

`GET /api/v1/owners/orders/{orderNo}/bill` 返回本人订单的核账状态和结算明细。`GET /api/v1/admin/stations/{stationId}/billing` 按游标列出授权站点的已结束订单，后接 `/{orderNo}` 查询明细与审计记录。运营商管理员可向 `/{orderNo}/evidence` 提交 `kind`、Unix 毫秒 `at`、`meterKwh` 及 `sourceNote`。类型为 `START`、`END`、`READING` 或 `EXCLUDE`，排除采样时表底为空。

缺少原会话读数时，设备心跳可收到 `QUERY_READING`。签名域为 `bill-reading`，包含独立 `commandId`、启动指令号、订单、会话、枪号、`readingAt` 及截止时间。设备通过心跳的 `billReading` 返回原标识和对应时刻的累计表底，无记录时读数为空。设备补读与人工依据均只用于同一订单。账单、分段明细及订单状态在同一事务保存。[V12 迁移](star-charge-server/src/main/resources/db/migration/V12__charging_bills.sql)

## 站点充电优惠券

V19 新增站点领券活动，沿用同一张车主券表和结算算法。后台前缀 `/api/v1/admin/stations/{stationId}/coupon-campaigns`：`GET` 分页查看本站活动，`POST` 发布，`POST /{campaignId}/close` 停止新领取。发布体示例：`{"requestId":"d2719aca-8dc8-4776-9efa-02c50818c287","name":"满五减一","amount":"1.00","minimumAmount":"5.00","quantity":50,"claimDays":7,"validDays":30}`。仅所属运营商管理员可操作，发布和停止均记录审计；同一请求号改动条款返回 409。

H5 使用车主令牌调用 `GET /api/v1/owners/coupon-campaigns` 浏览可领取活动，两端列表均支持 `beforeId`、`size`。`POST /api/v1/owners/coupon-campaigns/{campaignId}/claim` 无请求体，首次成功扣减一份库存并返回车主券；重试返回本人原券。领取期从发布起算，使用期从领取起算，截止时刻不包含在有效期内。新领取遇到领完、截止或已停止返回 409，非公开营业站点返回 404。无需示例活动或额外初始化脚本，可通过后台发布自己的活动。[V19 迁移](star-charge-server/src/main/resources/db/migration/V19__station_coupon_campaigns.sql) · [前端操作](../README.md#发放和使用站点充电券)

运营商管理员也可调用 `POST /api/v1/admin/stations/{stationId}/billing/{orderNo}/coupons` 人工发券：提交 `requestId`、`name`、`minimumAmount`、`validDays` 和优惠条款。已结束订单确定站点和领取人；相同请求返回原券。车主使用 `GET /api/v1/owners/coupons` 查看本人券，`usedOrder` 指向实际抵扣订单。[V13 迁移](star-charge-server/src/main/resources/db/migration/V13__station_charging_coupons.sql)

V20 不增加路由。两种发券方式均支持以下条款，活动、领券和已有券的响应均返回 `couponType`、`amount`、`payPercent`：

| 类型 | 请求中的优惠字段 | 示例 |
| --- | --- | --- |
| `FIXED`（不传类型时的默认值） | 只传正面额 `amount` | `"amount":"3.00"`，最多减 3 元 |
| `DISCOUNT` | 只传整数 `payPercent`，范围 1–99 | `"couponType":"DISCOUNT","payPercent":80`，支付 80%，即八折 |

不适用的优惠字段在响应中为 `null`。请求同时给两种优惠、缺少所选优惠或比例越界均返回 400；复用同一请求号但改变类型或数值返回 409。领取时复制条款，不在结算时读取活动的当前优惠。旧请求及历史满减券无需补数据。[V20 迁移](star-charge-server/src/main/resources/db/migration/V20__station_percentage_coupons.sql) · [OpenAPI](docs/openapi.json)

结算先按原费率得到电费与服务费合计，再从本站、本人、达到门槛且在停充时刻有效的未用券中择优。满减不超过合计；折扣按 `应付 = 合计 × payPercent ÷ 100` 四舍五入到分，`抵扣 = 合计 − 应付`。实际抵扣大者优先，再比到期时间、车主券 ID（均升序），抵扣为零不耗券。核销一张券和生成唯一账单在同一事务提交。账单、钱包和后续支付继续使用已记录金额，不重算历史订单。

## 会员等级领券权益

功能 V30 使用 [Flyway V27](star-charge-server/src/main/resources/db/migration/V27__level_coupon_benefits.sql) 为站点领券活动增加预留标志、配置版本及最低等级。历史活动仍为普通活动，已领券与库存不变。普通发布请求可继续省略 `reserveForLevels`；传 `true` 时先预留，配置最低等级前不可领取。

| 方法和路径 | 权限与用途 |
| --- | --- |
| `PUT /api/v1/admin/stations/{stationId}/coupon-campaigns/{campaignId}/level-benefit` | 所属运营商管理员；提交 `expectedRevision`、`guideRevision`、`minRank`。`minRank=0` 撤回；启用时按最新指南确认等级，版本不一致返回 409。 |
| `GET /api/v1/owners/operators/{tenantId}/level-benefits` | 车主本人；支持 `beforeId`、`size`，返回 `AVAILABLE`、`LEVEL_REQUIRED`、`CLAIMED` 或 `SOLD_OUT`。仅列指定运营商可见站点仍在领取期内的活动。 |
| `POST /api/v1/owners/coupon-campaigns/{campaignId}/claim` | 复用无请求体的原接口。首次领取按该运营商最新同序号等级及本人当前成长值校验；已领重试返回原券，不重复扣库存。 |

活动绑定后不再转回公开领取。等级说明撤回或相同序号不再存在时，该权益暂停新领。已发出的券继续按原条款和使用期限核销；付费会员套餐赠券是独立流程。[操作指南](../README.md#配置和领取会员等级券) · [OpenAPI](docs/openapi.json)

## 充电账单支付宝沙箱支付

车主以 Bearer 身份调用 `POST /api/v1/owners/orders/{orderNo}/payment` 获取已签名的手机网站收银台地址。服务读取已结算账单的应付金额，待付期间复用商户支付单号。`POST /api/v1/owners/orders/{orderNo}/payment/query` 返回 `NOT_STARTED`、`PENDING`、`CLOSED` 或 `PAID`。当前统一使用一个沙箱商户收款，支付单与流水保留原充电订单的运营商归属。[IDEA 沙箱配置与操作](../README.md#在-idea-配置支付宝沙箱支付)

`POST /api/v1/payments/alipay/notify` 接收支付宝 `application/x-www-form-urlencoded` 原始通知。RSA2 验签通过后核对 AppID、卖家 PID、商户单号、支付宝交易号和金额。成功通知或官方 SDK 验签成功的查单结果，均在同一事务内完成充电订单并登记唯一流水。回调成功返回纯文本 `success`，校验失败返回 `failure`。

收银台有效期为 15 分钟。到期后先查单，已成功的交易补记入账，等待买家支付的交易向渠道关单。确认关闭后可发起新的支付单。渠道查无交易时，再次付款沿用原商户单号。查单或关单结果不确定时保留原单待核对。支付记录可从车主账单和获授权站点的账单详情读取。[V14 迁移](star-charge-server/src/main/resources/db/migration/V14__alipay_charging_payments.sql)

## 充电账单原路退款

车主在 `/api/v1/owners/orders/{orderNo}/refunds` 使用 `GET` 查看退款明细和可退余额，使用 `POST` 提交 `requestId`、`amount` 和 `reason`。同一请求号重复提交相同内容会返回原申请。不同请求在原订单下串行核对额度，累计已退和已占用的总额以原支付流水实付金额为限。

站点接口位于 `/api/v1/admin/stations/{stationId}` 下。`GET /refunds/pending` 列出待审核申请，`GET /billing/{orderNo}/refunds` 查询订单退款明细。运营商管理员用 `POST /refunds/{refundNo}/review` 提交 `approve` 和 `note`。审批与操作日志同事务保存。批准的退款单占用额度至退款确认，驳回即时释放额度。

服务以原支付商户、支付宝交易号和固定的 `out_request_no` 提交退款。核对任务使用 `alipay.trade.fastpay.refund.query`，验签并核对原商户支付单号、支付宝交易号、退款请求号、单笔退款金额和 `REFUND_SUCCESS` 状态后写入唯一流水。收款通知地址同时接收带退款标识的支付宝通知，验签后唤醒原单的查单任务。渠道结果不明时保留原退款号和额度，服务重启后继续核对。[V15 迁移](star-charge-server/src/main/resources/db/migration/V15__charging_refunds.sql)

## 运营商会员套餐与车主目录

后台接口的共同前缀是 `/api/v1/admin/operators/{tenantId}/membership-plans`。使用该运营商管理员的 Bearer 令牌。缺少有效令牌返回 401，站长或未获该运营商授权的管理员访问返回 404。

| 接口 | 参数与结果 |
| --- | --- |
| `GET` 共同前缀 | 查询草稿及已上架套餐。按 ID 升序，以 `afterId` 和 `size` 翻页。 |
| `POST` 共同前缀 | 创建草稿。提交 UUID `requestId`、`name`、`price`（元）、`durationDays`（正整数）、`benefits`，可选 `giftPoints`（0–1000000 的整数，省略或空默认为 0）。相同创建请求不会重复建套餐。 |
| `PUT` 共同前缀 `/{id}` | 在请求体中提交套餐内容，查询参数 `expectedRevision` 取列表中的 `revision`。省略 `giftPoints` 或传 `null` 保留原值，显式传 0 停止赠送。调整赠分也会更新版本；已上架的新条款立即对新购买单可见。 |
| `PUT` 共同前缀 `/{id}/publication` | 查询参数 `expectedRevision`、`published=true` 或 `false`，用于上架或下架。 |
| `GET /api/v1/membership-plans` | 匿名查询启用运营商已上架的套餐。支持 `tenantId`、`afterId` 和 `size`，返回 `items`、`nextAfterId` 及可筛选的 `operators`。 |

两个列表的 `size` 默认 20，范围 1 至 100。响应金额为两位小数字符串，例如 `"19.90"`。编辑或上下架携带过期版本时返回 409 `PLAN_CHANGED`，刷新后可按最新版本重试。创建、内容变更和上下架都会在同一事务内写入操作日志。

Flyway V17 在本机现有业务库创建 `member_plan`，以运营商和请求号的唯一约束避免重复创建套餐，用版本号校验并发修改。[V17 迁移](star-charge-server/src/main/resources/db/migration/V17__operator_membership_plans.sql) · [后台和 H5 操作步骤](../README.md#配置和查看会员套餐)

## 运营商会员等级说明

| 方法与路径 | 权限及行为 |
| --- | --- |
| `GET /api/v1/admin/operators/{tenantId}/membership-levels` | 仅本运营商管理员；返回 `tenantId`、`operatorName`、`revision`、`publishedAt`（Unix 毫秒）及 `levels`。从未发布时版本为 0、时间为空、列表为空。 |
| `PUT /api/v1/admin/operators/{tenantId}/membership-levels` | 携带后台令牌、UUID 请求号、刚读取的版本和**完整**的等级列表；成功立即发布，返回已保存的版本。传 `levels: []` 发布撤回版本。 |
| `GET /api/v1/membership-levels` | 无需登录；可传 `tenantId` 只看一家。`afterId` 默认 0，`size` 默认 10、范围 1–20，按运营商 ID 升序分页。`items` 内每家包含完整等级列表，`nextAfterId` 为下一页游标或 `null`。未发布、已撤回或停用的运营商不会出现在目录中。 |

首次发布的请求体示例：

```json
{
  "requestId": "61807d7c-772c-45c8-9a42-f31324b823f9",
  "expectedRevision": 0,
  "levels": [
    { "name": "基础", "minGrowth": 0, "description": "会员起点" },
    { "name": "银卡", "minGrowth": 100, "description": "银卡门槛为 100 成长值" }
  ]
}
```

单次最多 20 级；按数组顺序返回从 1 开始的 `rank`。名称（1–32 字符）和说明（1–200 字符）去除首尾空白；同版名称不区分大小写、不重复。门槛是 0–1,000,000,000 的整数，首级为 0，后续严格递增。条款不合规返回 400，不保留半个版本。同一运营商用原请求号、原基线和相同条款重试会返回原发布结果，即使后来已撤回。复用请求号改内容返回 409 `LEVEL_REQUEST_REUSED`，使用过期基线发布新版本返回 409 `LEVEL_REVISION_CHANGED`。跨运营商或仅有站长授权返回 404。

等级说明与付费套餐和积分独立。发布条款只写版本与审计，不写个人等级、不发成长值或权益；下次查询个人等级时使用新的公开门槛。[V25 迁移](star-charge-server/src/main/resources/db/migration/V25__operator_membership_levels.sql) · [前后端操作步骤](../README.md#发布和查看会员等级说明)

## 会员充电成长值

| 方法与路径 | 权限及行为 |
| --- | --- |
| `GET /api/v1/admin/operators/{tenantId}/growth-rules` | 仅本运营商管理员；返回 `tenantId`、`operatorName` 和 `current`。未发布时 `version=0`、`growthPerYuan=0`、`publishedAt=null`。 |
| `PUT /api/v1/admin/operators/{tenantId}/growth-rules` | 例如 `{"requestId":"81807d7c-772c-45c8-9a42-f31324b823f9","expectedVersion":0,"growthPerYuan":3}`。倍率 0–100，0 表示暂停；发布成功返回版本、倍率和发布时间（Unix 毫秒）。同号同基线同条款重试返回原版本。请求号改作他用返回 409 `GROWTH_REQUEST_REUSED`，基线过期返回 409 `GROWTH_VERSION_CHANGED`。跨租户或仅有站长权限返回 404。 |
| `GET /api/v1/owners/growth` | 仅限登录车主。`accounts` 汇总本人所有有过流水的运营商（退清仍显示 0）；`items` 可用 `tenantId` 筛选，按 ID 倒序，以 `beforeId` 续页。`size` 默认 20、范围 1–100；`nextBeforeId=null` 是末页。余额 `balance` 和增减量 `delta` 为整数字符串。`kind=EARN/REFUND`，`sourceNo` 为支付或退款单号，`orderNo` 可回查原订单。 |

成长值不要求购买会员，和积分分开。首次核实充电付款时读取该运营商**已提交**的规则，将 `floor(实付元数) × growthPerYuan` 与原支付同事务入账；未配置、已暂停、停用运营商或不足一元不记流水。已确认的支付再次通知/查单不会重新取规则。没有历史补发，也不计入套餐购买或优惠抵扣。

退款按原支付串行处理，只在渠道确认并入账后计算：`增减量 = (floor(退款后净实付) − floor(退款前净实付)) × 原单倍率`。未跨整元不写零流水；原单没发过则不扣。每条记录保留 `ruleVersion` 和对应的 `growthPerYuan`，分次退款总扣回不超过原发放量。个人等级判定不在本接口内。[迁移与约束](star-charge-server/src/main/resources/db/migration/V26__membership_charging_growth.sql) · [后台与 H5 操作](../README.md#配置和查看会员成长值)

## 个人等级与升级进度

`GET /api/v1/owners/membership-levels` 需要 `ownerBearer`，仅按登录车主身份查询。可传 `tenantId`（正整数）；`afterId` 默认 0，`size` 默认 10、范围 1–20。按运营商 ID 升序返回 `items`，用 `nextAfterId` 续页，末页为 `null`。未登录、令牌失效或误用后台令牌返回 401；非法筛选或分页参数返回 400。匿名的 `GET /api/v1/membership-levels` 仍只返回公开说明。

每家返回 `tenantId`、`operatorName`、公开说明 `revision`、成长值 `balance`、`currentLevel`（含名称、级序、门槛和说明）与 `nextLevel`。例如余额 `"12"`、当前白银门槛 12，下一级为 `{"rank":3,"minGrowth":15,"name":"黄金","remainingGrowth":"3"}`；最高级或仅有首级时 `nextLevel=null`。余额和差额均为整数字符串。

同一次只读事务取当前页最新公开版本及本人在这些运营商的 V26 流水净额。选择门槛**小于等于余额**的最高一级；无流水按 0，不要求购买会员。未发布、最新版本撤回或运营商停用均不返回，仍可在成长值接口查历史流水。退款入账或重新发布后，下次查询直接按新余额和门槛判定。无 SQL 变更：不保存推导等级，不改变积分、券或会员权益。[查询实现](star-charge-server/src/main/java/com/starcharge/server/owner/OwnerMembershipLevels.java) · [H5 操作](../README.md#查看我的会员等级)

## 运营商会员名单

`GET /api/v1/admin/operators/{tenantId}/members` 需要 `adminBearer` 和指定运营商的管理授权。无令牌或车主令牌返回 401；跨运营商、仅站长或仅平台权限、运营商停用或不存在均返回 404。只在授权后读取名单与说明版本。

| 参数 | 约定 |
| --- | --- |
| `rank` | 省略表示全部；1–20 为当前公开说明中的等级序号，0 仅匹配未判级。请求有效但不存在的等级返回空页，不回退为全部。 |
| `revision` | 可选非负整数；筛选或续页时传首次返回的 `guide.revision`（未发布为 0）。不一致返回 409 `MEMBER_DIRECTORY_REVISION_CHANGED`，应清除原筛选与游标重新读取。 |
| `afterId`、`size` | 从大于 `afterId`（默认 0）的车主编号继续。`size` 默认 20、范围 1–100；先按等级筛选再分页。非法参数返回 400。 |

响应包含 `guide`（运营商、版本、等级定义）、`items` 和 `nextAfterId`（末页 `null`）。例如名单行 `{"ownerId":"42","maskedPhone":"138****1234","balance":"8","levelRank":2}`；按 `levelRank` 从同一响应的 `guide.levels` 取名称。尚未发布或已撤回时 `levelRank=null`，名单与余额仍可读。车主编号、游标和成长值均按字符串传递。

名单取本运营商的充电订单、会员购买单（不限状态）及所属站点已发给车主的券，按车主去重。购买单和券只确定业务关系，不产生额外成长值。每次查询在同一只读事务内汇总本运营商的成长流水，以与 H5 相同的门槛判级；分页版本校验不冻结跨请求发生的退款或其他交易，刷新可看到最新状态。本功能不读出完整手机号，不修改会员权益，**无 SQL 变更**。[查询实现](star-charge-server/src/main/java/com/starcharge/server/admin/OperatorMembers.java) · [后台操作](../README.md#在后台按等级查看会员列表)

## 租户内车主详情

V51 新增 `GET /api/v1/admin/operators/{tenantId}/members/{ownerId}`，使用 `adminBearer`。只有启用运营商的管理员能查看本运营商名单内的车主；未获授权、车主不存在或没有业务关系均返回 `404`。详情复用现有名单、成长等级及消费口径，只显示脱敏手机号，不返回完整手机号、渠道交易号或二维码令牌。

`orders` 包含本运营商的全状态充电订单，按内部订单 ID 倒序；`size` 默认 20、范围 1–100，续页将 `orders.nextBeforeId` 传入 `beforeId`。`spending` 是本运营商累计消费和成功退款，不受订单翻页影响。仅有购买单或站点券时订单可为空。接口只读，响应不缓存，不修改账号状态；无 SQL 变更。[契约](docs/openapi.json)

V52 在同一前缀 `/api/v1/admin/operators/{tenantId}/members/{ownerId}` 下增加两个只读查询，沿用 `adminBearer`、名单校验以及 `Cache-Control: no-store`。两者独立按记录 ID 倒序分页，`size` 默认 20、范围 1–100；以响应的 `nextBeforeId` 续页，末页为 `null`。

| 接口 | 范围与口径 |
| --- | --- |
| `GET …/coupons` | 仅本运营商站点发给该车主的券，含可用、已使用和已过期，不隐藏已撤下的活动券。 |
| `GET …/points` | 余额和流水均仅限该车主在本运营商的账本，含充电实付、退款冲回与会员赠分。余额不随分页变化；无流水时 `accounts=[]`，有过流水且扣至零时返回字符串 `"0"`。 |

不发券、核销、增减积分或调整权益，H5 查本人权益的接口不变。无 SQL 变更。[契约](docs/openapi.json)

V53 新增 `GET /api/v1/admin/operators/{tenantId}/members/{ownerId}/activity`。同样需要 `adminBearer` 和本运营商名单权限，响应不缓存。`items` 合并以下存量业务记录：

| `kind` | 使用的时间和记录 |
| --- | --- |
| `ORDER_CREATED`、`CHARGING_STARTED`、`CHARGING_ENDED` | 下单时间、已记录的充电开始及结束时间；没有对应时间不推断启停。 |
| `PAYMENT`、`REFUND` | 充电实付及成功退款的本地入账时间，不使用渠道时间或待处理记录。 |
| `MEMBERSHIP_PAID` | 已付款会员购买的本地入账时间。 |
| `COUPON_ISSUED` | 站点券发放或领取时间，含人工券、活动券和会员赠券。 |

按时间倒序，相同毫秒按类型和来源记录编号倒序（不代表先后因果）。`size` 默认 20、范围 1–100，原样传回 `nextCursor` 为 `cursor` 续页，末页为 `null`。资金事件的 `amount` 为两位小数字符串，退款以正数表示，其他事件为空；`referenceNo` 是业务单号或券号，不含渠道交易号。不采集浏览、定位等额外数据；无 SQL 变更。[契约](docs/openapi.json)

## 运营商会员消费统计

`GET /api/v1/admin/operators/{tenantId}/members/{ownerId}/spending`：两个路径参数均为正整数。仅启用运营商的管理员可查本运营商名单内的一位车主；无后台令牌（包括使用车主令牌）返回 401。未获运营商授权、运营商已停用、车主不存在或在本运营商无业务关系均返回同一 404。名单内没有消费返回 200，不返回车主在其他运营商的记录。

| `data` 字段 | 口径（金额均为两位小数字符串） |
| --- | --- |
| `chargingPaid`、`chargingCount` | 本人、本运营商已入账的充电支付金额及笔数；待支付账单不计。 |
| `membershipPaid`、`membershipCount` | 已确认付款的会员购买单快照价及笔数，含续费。不按当前套餐价计算。 |
| `summary.refunded`、`refundCount` | 已入账的充电原路退款金额及笔数；同一单的多笔退款分别计入，申请、审核、处理中不计。 |
| `summary.paid`、`summary.netPaid` | 实付为充电加会员购买；净支出为实付减成功退款。退清保留原实付和退款笔数。 |
| `summary.discounted` | 已出账单实际核销的优惠，非现金；即使整单由券抵扣也不计入实付。 |

权限、名单关系及统计在同一只读事务内查询；只返回汇总，不含完整手机号、渠道交易号或其他运营商名称。`summary` 与在 H5 钱包选择相同运营商时的 `summary` 完全同形，不受钱包明细类型和分页影响。**无 SQL 变更**，无统计表、回填或新增写入。[金额来源](star-charge-server/src/main/java/com/starcharge/server/owner/OwnerWallet.java) · [前后端核对步骤](../README.md#在后台核对会员消费)

## 会员购买、开通与续费

**套餐赠券（V24）：**创建或编辑套餐可传 `giftCoupon`，例如 `{"stationId":"1","name":"月卡八折券","couponType":"DISCOUNT","payPercent":80,"minimumAmount":"3.00","validDays":7}`。固定面额用 `couponType: "FIXED"` 和 `amount`，不要同时传 `payPercent`。新建不传则不赠券；编辑省略保留原值，显式 `null` 取消。新配置必须选本运营商已发布且营业的站点，选站可用 `GET /api/v1/admin/stations?tenantId=1&publicOnly=true` 分页读取。`giftCouponStationAvailable=false` 表示已配的站点不可售，公开目录及新购暂时排除该套餐；恢复营业后即可再次购买。

每张购买单快照返回 `giftCoupon`，付款前不发券；验签入账和发券、续期、赠分同事务提交。重复通知或主动查单不会多发；更新套餐或撤回站点不取消原单约定。`GET /api/v1/owners/coupons` 返回 `sourceKind`（`MANUAL` / `CAMPAIGN` / `MEMBERSHIP`）和可空 `membershipPurchaseNo`；传可选查询参数 `membershipPurchaseNo` 只返回该单发给本人的券。积分与赠券可同时配置，赠券不产生会员收款，不占领券活动库存。充电时仍按原规则最多核销一张。[V24 迁移](star-charge-server/src/main/resources/db/migration/V24__membership_purchase_station_coupons.sql) · [后台与 H5 操作](../README.md#在-h5-购买和续费会员)

以下接口以 `/api/v1/owners/membership-purchases` 为前缀，使用车主 Bearer 令牌。车主只能读写本人购买单。

| 方法与相对路径 | 参数与行为 |
| --- | --- |
| `POST` 前缀 | 提交 `planId`、目录中的 `expectedRevision` 和 UUID `requestId`。相同请求重试返回原购买单。套餐下架或版本过期返回 409。 |
| `GET` 前缀 | `memberships` 返回各运营商当前生效权益、该段截止时间 `benefitEndsAt` 和总到期时间 `memberUntil`。`items` 按购买单从新到旧分页，以 `nextBeforeId` 作为下页 `beforeId`，`size` 默认 20，范围 1 至 100。 |
| `GET /{purchaseNo}` | 查看购买时的套餐快照、支付状态、支付宝交易号与权益起止时间。跨车主查询返回 404。 |
| `POST /{purchaseNo}/payment` | 发起或继续付款，返回购买单和沙箱收银台 `checkoutUrl`。每笔订单使用固定的商户单号。未配置支付宝时返回 503，可在配置后回到购买记录继续。 |
| `POST /{purchaseNo}/payment/query` | 主动核对支付宝付款，成功后返回已生效或排在已有期限之后的权益时段。查单和通知使用同一套入账逻辑。 |

新单状态为 `CREATED`，打开收银台时转为 `PENDING`。回调共用 `POST /api/v1/payments/alipay/notify`，核验签名、应用、收款商户、单号、交易状态和金额后，付款与权益时段在同一事务内记为 `PAID`。同一笔交易重复确认只发放一次。后端定时核对待付款交易，渠道确认关闭时记为 `CLOSED`，车主可重新选购。有效期采用左闭右开区间，每天按 24 小时计算。

Flyway V18 在现有业务库创建 `member_purchase` 一张表，包含购买时的套餐快照、收款商户、交易号、入账时间和权益期间。车主钱包的会员实付取自已付款购买单。[V18 迁移](star-charge-server/src/main/resources/db/migration/V18__membership_purchases.sql) · [H5 使用步骤](../README.md#在-h5-购买和续费会员)

**会员购买赠分（V23）：**`giftPoints` 来自创建购买单时的套餐版本，不接受车主指定分值。首购、续费使用同一规则；续费期限即使从未来开始，赠分仍在本次付款确认时入账。付款、发放期限和非零赠分要么全部成功、要么一起回滚。旧购买单（包括待付款单）、零赠分套餐均不发分，不因重放、改价或修改套餐而追补。赠分不是储值或货币收入，不改变钱包、对账、报表的金额。[V23 迁移](star-charge-server/src/main/resources/db/migration/V23__membership_purchase_gift_points.sql)

## 会员充电积分

`GET /api/v1/owners/points` 使用车主 Bearer 令牌。`accounts` 返回本人有积分流水的运营商及各自余额（退清后仍可查看零余额）。`items` 按流水 ID 倒序，可传 `tenantId` 筛选；`size` 默认 20、范围 1–100，续页沿用相同筛选和上一页的 `nextBeforeId` 作为 `beforeId`。未登录返回 401，不接受代查他人账户。

| 明细 `kind` | 来源 `sourceNo` 与金额 `amount` | 可回查的原始条款 |
| --- | --- | --- |
| `EARN` / `REFUND` | 充电支付单 / 退款单；该次充电实付或退款金额 | `orderNo`、`stationName`、`ruleVersion`、`pointsPerYuan`，不返回购买赠分条款。 |
| `MEMBERSHIP_GIFT` | 已付款的会员购买单号；该笔会员实付金额 | `planName`、`planRevision` 为购买时快照；充电订单、站点、倍率和充电规则版本均为空。 |

三种来源按同一流水 ID 倒序分页，余额按运营商分别汇总，充电退款不会扣除会员购买赠分。`recordedAt` 为本地入账毫秒；余额 `balance` 和变动 `delta` 为整数字符串，金额为两位小数字符串。

首次验证充电实付入账时，以本地入账时间判断该车主在本运营商是否有已付款且 `starts_ms ≤ 入账时间 < ends_ms` 的会员权益。每单发 `floor(实付元数) × 原单每元分值` 分，先取整再乘；不累计尾数，不计优惠抵扣，不因重放补分。会员购买只按套餐赠送固定分，不套用充电公式。充电退款按原支付串行结算：`积分变动 = (floor(退款后净实付) − floor(退款前净实付)) × 原单每元分值`。积分变化为零不写明细；退款不要求会员仍有效。支付及其积分、退款及其冲回分别在同一事务提交。[V21 积分流水](star-charge-server/src/main/resources/db/migration/V21__member_charging_points.sql) · [H5 使用步骤](../README.md#在-h5-查看会员积分)

明细新增 `ruleVersion`（原单版本，0 为系统默认）、`pointsPerYuan`（每满一元所获积分）。V21 已入账的积分及今后按默认规则获得的积分均为版本 0、分值 1；停发期间没有发分的支付也不会因规则恢复或支付通知重放而补记。

### 运营商积分规则版本

仅本运营商管理员可访问 `GET`、`POST /api/v1/admin/operators/{tenantId}/point-rules`。查询返回服务器时间 `asOf`、此时生效的 `current`、最新发布号 `latestVersion`、按版本倒序的历史 `items`。`size` 为 1–100（默认 20），续页将 `nextBeforeVersion` 传回 `beforeVersion`。默认规则不占发布历史。

发布示例：`{"requestId":"0d936a21-c872-4d87-8293-9fef30b75cbf","expectedVersion":0,"pointsPerYuan":3}`。分值为 0–100 的整数；省略 `effectiveAt` 或传 `null` 表示立即生效，预约须传未来的 Unix 毫秒数。首次发布的基线为 0，以后使用最新**发布**号而非当前**生效**号。相同请求重试始终返回首次结果；不同内容复用请求号、基线过期或重复预约同一时刻返回 409，回填过去时间或参数无效返回 400。未登录 401，非本运营商管理员 404。

规则发布与会员的充电实付入账按运营商锁协调；按本地首次入账毫秒（不是渠道付款时间或创建订单时间）选取当时已发布且 `effectiveAt ≤ recordedAt` 的最近生效版本，同毫秒取较高版本。版本不可修改、删除或追溯生效；以后预约的版本不会被提前发布的立即规则覆盖。规则和操作审计在同一事务写入。[V22 迁移](star-charge-server/src/main/resources/db/migration/V22__operator_point_rule_versions.sql) · [后台使用步骤](../README.md#在后台发布会员积分规则)

## 车主站内消息

V54 首版复用已有充电订单及支付退款入账记录，只查登录车主本人，使用 `ownerBearer`，两个接口均返回 `Cache-Control: no-store`。

| 接口 | 行为 |
| --- | --- |
| `GET /api/v1/owners/messages` | 按业务时间倒序分页；同毫秒按类型和记录编号倒序。`size` 默认 20、范围 1–100，以 `nextCursor` 续页；`unreadCount` 为全部未读数，不受分页影响，不自动标记已读。 |
| `PUT /api/v1/owners/messages/{kind}/{sourceId}/read` | 用列表的 `kind` 和字符串 `sourceId` 标记单条消息，无请求体；重复或并发提交返回同一首次 `readAt`。不存在或非本人返回 404。 |

`CHARGING_STARTED`、`CHARGING_ENDED` 取已有开始及结束时间，后者须有已开始记录；`PAYMENT`、`REFUND` 只取成功入账流水。金额为两位小数字符串，非资金消息为空，不返回支付渠道交易号。旧业务记录直接可查，不回填或伪造消息。升级 [Flyway V38](star-charge-server/src/main/resources/db/migration/V38__owner_message_reads.sql)，只保存首次已读状态，不改变资金或充电流程；尚不含活动、系统通知、设备异常通知和外部推送。[契约](docs/openapi.json)

## 车主钱包交易明细

`GET /api/v1/owners/wallet` 使用车主 `ownerBearer` 令牌，身份取自当前登录账号。`tenantId` 可限定运营商，`kind` 可选 `PAYMENT`（充电实付）、`MEMBERSHIP`（会员实付）、`DISCOUNT`（优惠抵扣）或 `REFUND`（已入账的原路退款）。`size` 默认 20，范围 1 至 100。翻页时把上次的 `nextCursor` 原样传入 `cursor`，并沿用原筛选。未登录或账号停用返回 401，无效游标或筛选参数返回 400。

`operators` 只列出本人有流水的运营商。`summary` 按所选运营商统计所有类型的累计金额，金额以两位小数字符串返回。`items` 按本地入账时间倒序排列，每条记录含原单号、运营商及可核对的业务单号。充电交易含站点快照，会员实付的 `stationName` 为空。支付与退款取自成功入账流水，优惠取自原账单的实际抵扣金额。旧账单缺少核销券资料时仍显示原抵扣金额。`bookedAt` 为本地入账毫秒时间戳，`channelAt` 为可取得的渠道确认时间。会员实付需完成 V18 迁移。[H5 操作说明](../README.md#在-h5-查看我的钱包)

## 运营商每日资金对账

四个接口共用路径 `/api/v1/admin/operators/{tenantId}/reconciliation/{day}`。`day` 使用北京时间的 `yyyy-MM-dd`。站长通过 `stationId` 限定授权站点；导入、处理差异和查询处理历史使用运营商管理员权限。

| 方法和相对路径 | 用途 |
| --- | --- |
| `GET` | 查询本地与渠道收款、退款、净收款和逐笔结果。支持 `stationId`、`differencesOnly`、`page`、`size`。金额以两位小数字符串返回。 |
| `POST /statement` | 以 multipart 的 `file` 字段提交 CSV，查询参数 `expectedRevision` 首次为 `0`，替换时传最新版本。 |
| `POST /reviews` | 提交差异行的 `kind`、`number`、`evidenceHash` 和 `note`。证据或版本变化返回 409。 |
| `GET /reviews` | 按 `page`、`size` 查询该日历次处理说明及当时的证据快照。 |

`finance_statement` 以运营商和交易日标识账单，保存当前版本和文件 SHA-256。`finance_statement_line` 保存逐笔金融字段，`finance_difference_review` 保存处理快照。导入按运营商加锁，替换、归属校验和导入审计在同一事务内完成。只有本地入账时间的历史流水初期按入账日展示，导入对应单号后归入渠道账单日。新流水若取得签名渠道确认时间，则优先按该时间匹配未导入的流水。对账保留原支付、退款金额和状态。[V16 迁移](star-charge-server/src/main/resources/db/migration/V16__daily_reconciliation.sql) · [后台使用步骤](../README.md#运营商每日资金对账)

会员实付以 V18 `member_purchase.state='PAID'` 和购买价格计入本地收款。对账单已有该购买单号时按账单日归属，其他情况优先使用验签时间，再使用本地入账时间。逐笔接口沿用 `kind=PAYMENT`，关联会员原单时另有 `membershipPurchaseNo`。渠道单号和交易号指向不同业务单时，`conflictingReferences=true`，成功渠道金额计入运营商总收款并列入差异，待核查的归属不进入会员分项。跨运营商的会员单号或支付宝交易号会使整份导入回滚。旧版已导入的外部会员流水及其复核证据在读取时按当前归属过滤。

## 财务日报、月报与 Excel 导出

四个 GET 接口共用 `/api/v1/admin/operators/{tenantId}/financial-reports`。日报、月报和导出支持按授权站点查询。会员购买单核查只对本运营商管理员开放。站长查询报表时必须传获授权的 `stationId`。未登录返回 401，超出授权范围返回 404，无效交易日或月份返回 400。

| 相对路径 | 返回内容 |
| --- | --- |
| `/daily/{day}` | `day` 形如 `2026-11-10`。返回收退款笔数、金额、净收款、渠道账单版本及差异笔数。运营商收款包括充电和会员实付。 |
| `/monthly/{month}` | `month` 形如 `2026-11`。`days` 含北京时间自然月所有日期，`total` 为同期合计。`coveredDays` 表示已导入账单的天数。 |
| `/export/{period}` | 期间接受上述日期或月份，返回 `.xlsx`，包含报表汇总和每日明细。`sys_operation_log` 记录 `FINANCE_REPORT_EXPORT`、操作人、运营商、站点和期间。 |
| `/membership-purchases/{purchaseNo}` | 按本运营商和购买单号返回 `MemberPurchase`，含下单时的套餐版本、价格、期限、权益、赠分，以及交易号和状态。站长或跨运营商查询返回 404。 |

日报、月报和每日对账的 `membershipPayments` 和 `membershipPaid` 分别表示总收款中可归属的会员笔数和金额。Excel 在原有列后追加运营商会员分项。未导入的日期在渠道栏留空，站点导出沿用本站收退款列。

查询与导出复用 V16 的流水归属、差异证据和权限规则，并读取 V18 已付款会员购买单。每次请求在同一个可重复读事务里统计。`local` 始终汇总本地实际收退款，`channel` 只含已导入账单的成功流水。未导入的单日或全月没有任何账单时 `channel` 为空，已导入的空账单则有明确的零金额。跨站归属冲突与无法归属站点的渠道流水由运营商核查。API 金额以两位小数字符串返回，Excel 常规金额按数值写入，超过 15 位精度的金额按文本保留到分。无 SQL 变更。[后台使用步骤](../README.md#查看财务日报月报和导出-excel)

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

在 MySQL 8 验收时，连续启动业务服务两次，核对 `flyway_schema_history` 中 V1 至 V26 每个版本各有一条成功记录。导入示例数据两次后，两个运营商应共保有三个示例站，其中只有两个可从公开接口查到。

### 附近公开站点

`POST /api/v1/stations/nearby` 无需登录，只读查询。JSON 请求体必须包含 WGS84 `longitude`（−180 至 180）和 `latitude`（−90 至 90），最多 6 位小数。参数非法返回 `400 INVALID_PARAMETER`。应用不保存查询坐标；部署时不要在网关或数据库诊断日志中抓取此接口的请求体或查询参数。

```sh
curl -fsS http://localhost:8080/api/v1/stations/nearby \
  -H 'Content-Type: application/json' \
  --data '{"longitude":120.15507,"latitude":30.27408}'
```

响应为 `Cache-Control: no-store`，`data` 为数组（无匹配时为 `[]`）。仅返回 20 公里内有有效坐标、已发布且营业、运营商未停用的站点，上限 20 条。按原始直线距离升序，相同距离按站点 ID 升序；各站含普通公开字段以及四舍五入到米的 `distanceMeters`。

### 公开站点地区与枪位筛选

`GET /api/v1/stations` 的查询参数与 `POST /api/v1/stations/nearby` 的 JSON 请求体支持同一组可选条件。省略表示不限，枪数和功率也可填 0。非法值返回 `400 INVALID_PARAMETER`。

| 字段 | 取值与含义 |
| --- | --- |
| `minAvailableGuns` | 0–100 的整数，最少匹配空闲枪数。 |
| `minPowerKw` | 0–99999.99，最多两位小数，空闲枪的最低额定功率。只填功率时至少一把空闲枪达标。 |
| `regionCode` | 六位字符串，如 `"330100"`（杭州市）。省、市包含下级区划，区县只匹配本级；格式有效但区划不存在也返回 400。 |

地区沿用后台 `@vant/area-data` 区划，与枪数和功率条件取交集。只存历史城市名的站点，只有在全国快照中能唯一对应市级时才参与相应省、市筛选，不推断区县。更新区划依赖时，在 `frontend/` 运行 `node scripts/station-region-data.mjs` 重新生成后端 `station-regions.json`，并运行前端快照一致性测试。

两条接口都在分页或附近结果上限之前筛选。若同时填写两个条件，只有达到所选功率的空闲枪才计入匹配数量。返回的 `availability` 仍是全站查询时的概况：`deviceCount`、`gunCount` 为已登记数量；`availableGunCount` 仅计设备在线、心跳未过期、未维护、枪位上报 `IDLE` 且无活跃订单占用的枪；`maxAvailablePowerKw` 为其中最高额定功率，无空闲枪时为 `null`。查询不返回枪号、设备编号、二维码或订单信息，也不预留枪位。

### 公开站点按当前费率排序

两条公开查询都可选填 `sort=PRICE_ASC`（附近查询填入 JSON 请求体）。按北京时间生效版本和时段的电费加服务费（元/kWh）升序，节假日覆盖按单站查价规则处理。排序先于分页或附近结果上限；已定价的结果包含 `currentUnitRate`。零元是有效单价；未定价站点在最后，不返回该字段。

- 普通目录同价或同为未定价时按站点 ID 升序。继续同一组筛选时，将上页的 `nextPriceCursor` 原样传入 `priceCursor`，不再使用 `afterId`；末页省略 `nextPriceCursor`。续页沿用首屏计价时刻，站点可见性和枪位仍实时查询。游标自首屏起有效 10 分钟，过期或参数与排序不匹配返回 `400 INVALID_PARAMETER`，须从首屏刷新。
- 附近列表只在距查询点 20 公里内的匹配站点中排序，同价或同为未定价时按直线距离再按站点 ID 排列，最多 20 条，不分页。
- 省略 `sort` 时继续使用原站点 ID 游标分页或原距离排序，不返回排序单价。按价格排序的响应不缓存；列表单价不含停车费、折扣，也不是下单报价。

### 公开站点详情

`GET /api/v1/stations/{stationId}/details` 无需登录。返回公开资料、全站 `availability`、交流 `ac` 与直流 `dc` 各自的 `gunCount` 和 `availableGunCount`，以及按北京时间选出的 `currentPrice`（无生效费率时为 `null`）。交直流为枪位类型，不作为快慢充速度承诺。详情不缓存，不披露单枪标识、二维码或订单；充电价格和空闲状态仍以确认下单时为准。

`stationId` 为正长整型；非法编号返回 `400 INVALID_PARAMETER`，不存在、未发布、暂停营业或运营商停用统一返回 `404 RESOURCE_NOT_FOUND`。详情和单独查价不受列表排序影响。

## 使用 Apifox 测试后台权限

1. 在 IDEA 重新加载 Maven 工程，重启 **ServerApplication**。沿用现有数据库连接。Flyway 会补齐待执行版本，其中 [V2 迁移](star-charge-server/src/main/resources/db/migration/V2__admin_access.sql)，新增后台账号、角色、运营商及站点授权表，以及登录和发布审计表。
2. 在已导入 `sql/demo.sql` 的本地开发库执行下面的脚本。命令提示输入 MySQL 的 `star_charge` 密码。脚本可重复运行，示例登录账号由此步骤创建。

   ```sh
   mysql -h 127.0.0.1 -u star_charge -p --default-character-set=utf8mb4 star_charge < sql/demo_admin.sql
   ```

3. 在 Apifox 桌面端打开项目，进入「项目设置 → 导入数据」，选择 OpenAPI/Swagger，按 URL 导入 `http://localhost:8080/v3/api-docs`。也可以直接选择 [openapi.json](docs/openapi.json) 文件。请求环境的前置 URL 填 `http://localhost:8080`。后续可用同一地址重新导入或配置定时导入。
4. 先发 `POST /api/v1/admin/login`，Body 选 JSON。开发账号甲使用 `{"username":"demo_admin_a","password":"DemoA-Local-2026"}`，乙使用 `{"username":"demo_admin_b","password":"DemoB-Local-2026"}`。
5. 复制响应的 `data.accessToken`，在受保护接口的 Auth 中选择 **Bearer Token**，粘贴令牌值。Apifox 会生成 `Authorization: Bearer …` 请求头。需要对比两个账号时，可分别将令牌保存为本地环境变量 `token_a`、`token_b`，在 Token 一栏使用 `{{token_a}}` 或 `{{token_b}}`。

| 在 Apifox 发送的请求 | 对示例数据的预期结果 |
| --- | --- |
| `GET /api/v1/stations`，匿名 | 返回两家运营商的已发布站点。 |
| `GET /api/v1/admin/stations` | 无令牌时返回 401。甲登录后看到滨江示例站和本方草稿，乙只看到城北示例站。支持 `size` 和 `afterId`。 |
| `GET /api/v1/admin/stations/{id}` | 先用乙的列表取得城北示例站 ID，再用甲的令牌查此 ID，返回 404。乙查同一 ID 返回 200。 |
| `PUT /api/v1/admin/stations/{id}/publication` | 甲用 `{"published":true}` 发布本方草稿后，公开列表多一个站点。改回 `false` 可恢复示例数据。甲修改乙的站点返回 404。 |

权限在每次操作时读取。运营商管理员可以读写所授权运营商的站点。站长只能读取分配的站点。发布状态变更与审计记录在同一事务内提交。后台账号使用 BCrypt 校验密码，连续五次密码错误锁定十五分钟。JWT 有效期为一小时。本机默认每次启动生成随机签名密钥，重启后重新登录即可。多实例或需要重启后继续使用旧令牌时，为各实例配置相同的 `ADMIN_JWT_SECRET`，内容为至少 32 个随机字节的 Base64 表示，可用 `openssl rand -base64 32` 生成。

SpringDoc 1.8.0 从业务控制器生成接口文档。修改接口后执行 `mvn clean verify`，将 `star-charge-server/target/openapi.json` 复制到 `docs/openapi.json` 即可更新随工程交付的导入文件。
