# 星能充 · 本地开发

业务服务直接连接本机 MySQL。当前交付覆盖运营商入驻与站点授权、设备建档与计费、H5 找站与扫码建单、MQTT 启停与计量、账单核算、优惠券、支付退款及钱包。会员支持购买与续费、套餐赠分赠券、充电积分、公开等级说明、成长值规则与流水；车主可查个人等级和升级进度，运营商可按同一等级筛选自己的会员名单。财务支持运营商每日对账、日报、月报和 Excel 导出。完整清单及待验收项见[开发进度](backend/docs/后端开发进度.md)。后端使用 JDK 8、Maven 3.9，前端使用 Node.js 22 和 npm。

## 在 IDEA 中升级现有开发库

1. 在 IDEA 的 Maven 窗口重新加载 `backend/pom.xml`。打开「运行 → 编辑配置 → ServerApplication」，选 JDK 8，沿用能连接本机 `star_charge` 的 `DB_USER`、`DB_PASSWORD` 和原有连接地址。
2. 第一次开通平台管理账号时，添加两个环境变量。`PLATFORM_BOOTSTRAP_USERNAME` 填未使用的后台账号名，例如 `platform_admin`。`PLATFORM_BOOTSTRAP_PASSWORD` 填自己设置的密码，至少 8 个字符，UTF-8 长度最多 72 字节。该账号用于登录网页后台。已有平台管理员时直接使用原账号。
3. 停止旧的 **ServerApplication**，在 IDEA 中构建项目并用原运行配置启动。V27–V29 使用已有 V26 库，不执行新迁移；已有 V25 库会执行 V26，新增成长值规则和流水表，不给历史实付补记成长值。较早的库会先补齐中间迁移，无需重建。首次登录成功后，可以从运行配置中移除两个 `PLATFORM_BOOTSTRAP_` 变量。账号及授权已保存在 MySQL 中。
4. 在 IDEA 数据库控制台或 MySQL 客户端运行下面的查询。`version` 从 `1` 到 `26` 应各有一条记录，`success` 均为 `1`。

```sql
SELECT version, description, success
FROM star_charge.flyway_schema_history
ORDER BY installed_rank;
```

| 迁移 | 本次表结构变更 |
| --- | --- |
| [V3 平台与入驻](backend/star-charge-server/src/main/resources/db/migration/V3__platform_operator_onboarding.sql) | 新增平台授权表 `sys_platform_admin`，扩展 `sys_operation_log` 以记录入驻事由及目标管理员。 |
| [V4 站点资料](backend/star-charge-server/src/main/resources/db/migration/V4__station_business_details.sql) | 在 `charge_station` 增加经度、纬度、营业时间、电话和营业状态。历史站点默认营业，原发布状态保留。 |
| [V5 设备与充电枪](backend/star-charge-server/src/main/resources/db/migration/V5__device_and_gun_registry.sql) | 新建 `charge_device` 和 `charge_gun`。设备编号全平台唯一，枪号在同一台设备下唯一，每把枪有独立的二维码标识。 |
| [V6 站点计费版本](backend/star-charge-server/src/main/resources/db/migration/V6__station_price_versions.sql) | 新建 `charge_price_rule` 和 `charge_price_period`。站点首次发布价格前，车主端显示「本站暂无生效费率」。 |
| [V7 车主账户](backend/star-charge-server/src/main/resources/db/migration/V7__owner_accounts.sql) | 创建 `charge_owner`、`owner_sms_challenge`、`owner_sms_quota`。 |
| [V8 设备心跳](backend/star-charge-server/src/main/resources/db/migration/V8__device_heartbeats.sql) | 为 `charge_device` 增加通信密钥、最近上报时间、心跳接收时间和超时索引。 |
| [V9 扫码充电订单](backend/star-charge-server/src/main/resources/db/migration/V9__charging_order_start.sql) | 新增充电订单、订单费率时段、启动指令和设备回执四张表。 |
| [V10 实时计量](backend/star-charge-server/src/main/resources/db/migration/V10__charging_meter_samples.sql) | 新增 `charge_order_energy_record`，按订单和采样时间保存电表读数、功率、电压、电流及费用计算结果。 |
| [V11 车主停充](backend/star-charge-server/src/main/resources/db/migration/V11__charging_order_stop.sql) | 新增 `charge_stop_command` 和 `charge_stop_receipt`，每笔订单保留一条停充指令及收到的设备证据。 |
| [V12 分段账单](backend/star-charge-server/src/main/resources/db/migration/V12__charging_bills.sql) | 保存每笔订单的唯一账单、分段金额、设备补读和人工复核依据。 |
| [V13 站点充电券](backend/star-charge-server/src/main/resources/db/migration/V13__station_charging_coupons.sql) | 创建 `charge_owner_coupon`，按车主和站点保存优惠券、有效期及核销订单。 |
| [V14 充电账单支付](backend/star-charge-server/src/main/resources/db/migration/V14__alipay_charging_payments.sql) | 创建支付单、唯一支付流水及运营商关联约束。 |
| [V15 充电订单退款](backend/star-charge-server/src/main/resources/db/migration/V15__charging_refunds.sql) | 记录退款申请、审核和逐笔入账流水，关联原支付及运营商。 |
| [V16 每日资金对账](backend/star-charge-server/src/main/resources/db/migration/V16__daily_reconciliation.sql) | 创建 `finance_statement`、`finance_statement_line` 和 `finance_difference_review`，支付和退款流水增加可空的 `channel_ms`。 |
| [V17 运营商会员套餐](backend/star-charge-server/src/main/resources/db/migration/V17__operator_membership_plans.sql) | 创建 `member_plan`，按运营商保存价格、有效天数、权益说明、上架状态和版本。 |
| [V18 会员购买与续费](backend/star-charge-server/src/main/resources/db/migration/V18__membership_purchases.sql) | 创建 `member_purchase`，保存购买时的套餐内容、支付宝交易和每笔购买对应的权益起止时间。 |
| [V19 站点自助领券](backend/star-charge-server/src/main/resources/db/migration/V19__station_coupon_campaigns.sql) | 创建 `charge_coupon_campaign`，扩展 `charge_owner_coupon` 区分人工发放和自助领取，约束每人每活动限领一张。 |
| [V20 站点折扣券](backend/star-charge-server/src/main/resources/db/migration/V20__station_percentage_coupons.sql) | 活动与车主券各保存一种优惠：固定面额，或 1–99 的整数支付百分比；原有券均保留固定面额。 |
| [V21 会员充电积分](backend/star-charge-server/src/main/resources/db/migration/V21__member_charging_points.sql) | 新增 `member_point_entry`，以原支付或退款单号唯一记录积分变化，并关联发分时的会员购买单。 |
| [V22 运营商积分规则](backend/star-charge-server/src/main/resources/db/migration/V22__operator_point_rule_versions.sql) | 新增 `member_point_rule`，积分流水可引用原单规则；已有流水为空引用，永久按默认规则解释。 |
| [V23 会员开通与续费赠分](backend/star-charge-server/src/main/resources/db/migration/V23__membership_purchase_gift_points.sql) | 套餐配置和购买单快照新增固定赠分；积分流水支持按已付款会员购买单唯一赠送。 |
| [V24 会员开通与续费赠券](backend/star-charge-server/src/main/resources/db/migration/V24__membership_purchase_station_coupons.sql) | 套餐可配置一张站点券；购买时锁定条款，付款后按购买单唯一发券。 |
| [V25 运营商会员等级](backend/star-charge-server/src/main/resources/db/migration/V25__operator_membership_levels.sql) | 按运营商保存整版等级名称、成长值门槛及说明；空版本撤回，H5 只读最新公开版本。 |
| [V26 充电成长值](backend/star-charge-server/src/main/resources/db/migration/V26__membership_charging_growth.sql) | 按运营商保存成长值规则；按原支付和退款单唯一记账，退款沿用原规则。 |

## 在全新 MySQL 库上启动

只在首次准备本机开发库时，从仓库根目录以有建库和授权权限的账号执行下面两条命令。第二条命令首次创建 `star_charge` 数据库用户时会返回随机密码，将该值设为后端的 `DB_PASSWORD`。随后按上节配置并启动业务服务，Flyway 会从 V1 开始建表。

```sh
mysql -u root -p < backend/sql/00_create_database.sql
mysql -u root -p < backend/sql/01_create_local_user.sql
```

使用终端启动时，从仓库根目录在 macOS 的 zsh 中执行。下面的两次输入分别对应 MySQL 业务账号密码和自行设置的网页平台管理员密码。

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 1.8)"
export PATH="$JAVA_HOME/bin:$PATH"
mvn -f backend/pom.xml clean verify
export DB_USER=star_charge
read -rs 'DB_PASSWORD?MySQL 业务账号密码：' && export DB_PASSWORD
export PLATFORM_BOOTSTRAP_USERNAME=platform_admin
read -rs 'PLATFORM_BOOTSTRAP_PASSWORD?设置平台管理员密码：' && export PLATFORM_BOOTSTRAP_PASSWORD
java -jar backend/star-charge-server/target/star-charge-server-0.1.0-SNAPSHOT.jar
```

站点流程可直接使用 MySQL。需要联调本机 Redis 时，先启动 Redis，再把 `REDIS_HEALTH_ENABLED` 设为 `true` 并重启业务服务。连接默认使用 `127.0.0.1:6379`，也可设置 `REDIS_HOST`、`REDIS_PORT` 和 `REDIS_PASSWORD`。可从 `http://localhost:8080/actuator/health` 查看整体健康状态。

## 启动运营后台和车主 H5

以下命令从仓库根目录运行。首次安装前端依赖后，在两个终端分别启动后台和 H5。

```sh
npm ci --prefix frontend
npm run dev:admin --prefix frontend
```

```sh
npm run dev:h5 --prefix frontend
```

后台地址为 `http://localhost:5173`，H5 地址为 `http://localhost:5174`。两端通过 Vite 将 `/api` 转发到本机业务服务 `http://127.0.0.1:8080`。自定义后端端口时，在每个前端进程设置 `API_TARGET`。`npm test --prefix frontend` 运行区划回归与领券组件测试；`npm run build --prefix frontend` 检查 TypeScript 并构建两端。

## 验证从入驻到发布

1. 在后台用平台管理员账号登录，进入「运营商入驻」。填写运营商名称、唯一编号、首位管理员的账号密码和开通事由，点击「开通运营商」。
2. 退出并以新运营商管理员登录，在「站点管理 → 新建站点」填写名称和编号，在「所在城市」依次选择省份、城市和区县，再填写详细地址并保存草稿。三个下拉框均支持按名称搜索。编辑原来只填城市名的站点时，可保留旧值，也可补全区县。经纬度支持成对填写，营业时间和联系电话可按需补充。
3. 在对应站点的「更多操作」里点击「分配站长」，可开通新的站长账号，也可把本运营商已有站长分配到该站。一名站长可获配多个站点，解除授权后立即收回其访问范围。
4. 在营业站点的「更多操作」里点击「发布」，打开 H5 点击「刷新站点」，核对名称、地址和营业时间。撤回发布或暂停营业后，再次刷新 H5，站点会从目录中消失。

## 验证设备建档和扫码查枪

1. 用运营商管理员或获配该站点的站长登录后台，进入「站点管理 → 设备与充电枪 → 登记设备」。填写设备编号和名称，可补充厂商及型号。
2. 选中设备，点击「登记充电枪」，填写枪号、交流或直流类型及最大功率。点击「查看二维码」可以下载 PNG，也可以直接打开车主页面。
3. 使用已发布且正在营业的站点验收。H5 扫码页会显示站点、设备编号、枪号、类型、功率和状态。修改功率后，同一张二维码应显示新值。撤回站点或暂停营业后，扫码页会提示当前不可查询。新设备初始显示「离线」，枪位显示「待设备上报」。

在本机浏览器试用时，先按上节启动前端和 H5。用真机扫码时，手机需要能访问二维码里的 H5 地址。在两个终端分别运行下面的命令，将示例 IP `192.168.1.20` 换成本机实际局域网地址。部署时，在构建管理后台前将 `VITE_H5_BASE_URL` 设为车主可访问的 H5 站点地址。

```sh
npm --prefix frontend run dev -w h5 -- --host 0.0.0.0
```

```sh
VITE_H5_BASE_URL=http://192.168.1.20:5174/ npm run dev:admin --prefix frontend
```

## 验证站点计费和查价

1. 用**运营商管理员**登录，进入「站点管理 → 更多操作 → 站点计费 → 新建计费草稿」。站长可查看获配站点的费率和版本历史。
2. 填写规则名称。以分时计费为例，常规日 `00:00` 选峰时，电费填 `1.00`、服务费填 `0.30`。添加第二段，起点 `22:00` 选谷时，电费填 `0.50`、服务费填 `0.30`。单价单位为元/kWh，最多四位小数。节假日可添加指定日期的时段，每个日期均从 `00:00` 开始配置。
3. 保存后点击「发布版本」。生效时间留空可立即启用，也可填写未来的北京时间。发布后可通过「复制为新草稿」调价，原版本保留供查询。
4. 在 H5 的「找充电站」选择该站并点击「查看费率」，或打开该站充电枪的二维码，核对电费和服务费。公开查询要求运营商已启用、站点已发布且营业。

## 验证车主手机号注册与登录

重启 `ServerApplication` 自动执行 V7。在 IDEA 的运行配置将 `SPRING_PROFILES_ACTIVE` 设为 `local-sms` 可以在本机联调。打开 H5，在底部点「我的」，首次使用时点「注册账号」，填手机号、至少 8 位的密码，点击「获取验证码」。在本机 `~/.chargecloud/sms/<手机号>-REGISTER.txt` 读取本次六位码。验证码登录使用同目录 `<手机号>-LOGIN.txt`。注册后可刷新页面、退出并分别用密码和验证码登录。验证码 5 分钟有效，连续五次错误后失效。

真实短信使用阿里云 `SendSms`，在普通运行配置设置 `SMS_ACCESS_KEY_ID`、`SMS_ACCESS_KEY_SECRET`、`SMS_SIGN_NAME`、`SMS_TEMPLATE_CODE`，模板参数名为 `code`。`OWNER_JWT_SECRET` 可配置为至少 32 字节的随机密钥的 Base64 值，使一小时车主令牌在服务重启后继续有效。

## 在本机联调设备模拟器与心跳

1. 重启业务服务自动执行待应用的迁移，再启动本机 MQTT 3.1.1 Broker。Mac 可用 `brew install mosquitto` 安装，在终端前台运行 `mosquitto -p 1883`，默认监听回环地址。已有 Broker 可直接使用其地址和账号。
2. 在 IDEA 的 `DeviceApplication` 运行配置加入 `MQTT_URL=tcp://127.0.0.1:1883` 后启动。业务服务地址默认 `http://127.0.0.1:8080`，可通过 `DEVICE_SERVER_URL` 设置。若 Broker 需要登录，在设备服务和模拟器分别配置 `MQTT_USERNAME`、`MQTT_PASSWORD`。远程 Broker 支持 `ssl://`。
3. 用运营商管理员账号进入「站点管理 → 设备与充电枪」，选择已登记设备，点击「设备心跳密钥 → 签发新密钥」。保存此次显示的值。轮换密钥会使该设备的旧密钥失效。
4. 在仓库根目录使用 JDK 8 构建后运行下面的模拟器，将编号和枪号换为该站已登记的值。模拟器默认每 10 秒发布一次完整状态。

```sh
export MQTT_URL=tcp://127.0.0.1:1883
export SIM_DEVICE_CODE=DEMO_A-PILE-01
export SIM_GUNS='01=IDLE'
read -rs 'SIM_DEVICE_KEY?输入后台签发的设备密钥：' && export SIM_DEVICE_KEY
java -jar backend/star-charge-device/target/star-charge-device-0.1.0-SNAPSHOT.jar simulate
```

刷新后台设备列表和 H5 扫码页，可看到「在线」「空闲」。按 Ctrl+C 停止后，默认 45 秒无新心跳转为「离线」，枪位变为「待设备上报」。要单次上报故障，把 `SIM_MODE=once SIM_GUNS=01=FAULT` 放在上述 `java` 命令前。`SIM_MODE=offline` 可主动上报下线。对接协议使用 `starcharge/devices/<设备编号>/heartbeat` 主题、QoS 1 和非保留消息，正文和签名格式见[模拟器实现](backend/star-charge-device/src/main/java/com/starcharge/device/DeviceSimulator.java)。

## 在本机验证扫码启动充电

1. 在运营后台选一个已发布、营业中且有生效费率的站点，进入「设备与充电枪」。按上一节启动设备服务和持续运行的模拟器，确认目标枪显示「在线」「空闲」。
2. 点击该枪的「查看二维码 → 打开车主页面」，登录车主账户后返回充电枪。核对电费和服务费，点击「确认费率并启动充电」。订单详情先显示「待启动」，设备确认供电后显示「充电中」、开始时间和起始电表读数。点 H5 底部的「订单」可重新进入。
3. 检查掉线恢复时，停止模拟器并等待心跳超时。订单显示「待核实」，后台刷新设备资料可查看提示。用相同设备编号和日志目录重新启动模拟器，原单随设备确认恢复。日志默认保存在 `~/.chargecloud/simulator`，可用 `SIM_STATE_DIR` 指定目录。
4. 模拟设备故障停充时，停止持续运行的模拟器，以 `SIM_MODE=continuous SIM_GUNS=01=FAULT` 和原日志目录重新运行。设备上报本会话的结束记录后，原单进入「待核账」。再以 `01=IDLE` 启动可测试下一单。上述 `01` 替换为实际枪号。

业务服务的 `DEVICE_START_TIMEOUT_SECONDS` 默认 60 秒。模拟器的 `SIM_START_DELAY_MS` 默认 1500 毫秒，在下一次心跳时检查。要在页面观察「已收到指令」，可将心跳间隔设为 `SIM_INTERVAL_SECONDS=1`，启动延时设为 `SIM_START_DELAY_MS=5000`。

## 查看实时充电计量

重新加载 Maven 项目，重启业务服务 `ServerApplication`，让 Flyway 自动建表。启动新版设备服务 `DeviceApplication`、持续模式的设备模拟器和 H5。扫码启动充电后，打开「我的充电订单」中的对应订单，即可在「充电计量」看到已充电量、功率、电压、电流、时长、预估费用和采样时间。模拟器使用 240 V、15 A，以 3.6 kW 模拟供电；设置 `SIM_INTERVAL_SECONDS=1` 可以观察电量逐秒增加。

点击「刷新计量」可立即查最新采样。设备离线时保留最后一次有效读数与采样时间，恢复原会话后继续更新。WebSocket 暂不可用时页面会定时查询 HTTP 接口并尝试重连。H5 的同源代理需同时转发 `/api` 请求和 `/ws/v1/owner-meter` 的 WebSocket 升级请求，Vite 开发配置已包含两者。

## 在本机验证车主主动停充

1. 在 IDEA 重启 `ServerApplication` 以执行 V11，启动新版设备网关和持续模式的模拟器，沿用原 `SIM_STATE_DIR`。打开 H5「我的充电订单」，进入充电中的订单。
2. 点击「停止充电 → 确认停充」。页面先显示「停止中」，收到设备回执后显示「设备已收到停充指令」。等待实际断电期间继续计量。运营后台可在「设备与充电枪」点击「刷新」查看同一把枪的状态。
3. 设备确认本次会话结束后，订单显示「待核账」，可查看结束原因、时间和最终电表读数。在线且空闲的枪此时可供下一位车主扫码使用。若设备掉线，订单显示「待核实」，保留枪位；原模拟器重连后继续核对。

模拟器的 `SIM_STOP_DELAY_MS` 默认 1500 毫秒。设为 `8000`，配合 `SIM_INTERVAL_SECONDS=1`，可观察收到指令与实际断电之间的状态。

## 查看账单和复核读数

重启业务服务，更新设备模拟器后沿用原日志目录。在 H5 的已结束订单中查看「充电账单」并展开分段明细。系统使用建单费率快照，按起止表差分别结算电费和服务费，应付为零时直接完成订单。

缺少分界读数时系统向原设备请求历史读数。仍缺证据或电表回退时，运营商管理员在后台「站点管理 → 订单核账」选择订单，按提示填写设备表底、准确时间及原始依据，提交复核。系统保留原始记录、复核人和依据。站长可查询分配站点的账单。

## 发放和使用站点充电券

运营商管理员进入「站点管理 → 订单核账」，打开一笔已结束订单，展开「向本单车主发放充电券」。选择「满减券」并填面额，或选择「折扣券」并填支付比例（80 表示八折，85 表示八五折），再填名称、最低消费和有效天数。车主登录 H5 后，从「车主账户 → 我的充电优惠券」查看适用站点、有效期和抵扣订单。

无需先有订单也可自助领券：运营商管理员打开本站「更多操作 → 站点领券活动」，选择券类型和优惠，填写最低消费、发放张数、开放领取天数和领取后有效天数，点击「发布活动」。车主从 H5 首页进入「领券中心」，登录后领取，再切换到「我的券」核对。每个活动每人限领一张；领完、截止、手动停止或站点不再公开营业后，不再接受新领取。停止活动不撤销已领取的券。

结算按实际停充时刻，在本人满足门槛的本站券中只用最省钱的一张。例如原价 20.00 元，满减券省 3.00 元、八折券省 4.00 元，账单应付 **16.00 元**，满减券留待下次使用。折扣先将应付四舍五入到分，再算优惠：0.05 元打五折应付 0.03 元，抵扣 0.02 元。实际抵扣相同先用到期早的券，再用车主券 ID 小的；四舍五入后省不到一分钱则不耗券。账单和钱包显示实际抵扣，应付为零直接完成订单。

## 在 IDEA 配置支付宝沙箱支付

在支付宝开放平台的沙箱应用中启用手机网站支付，配置 RSA2 应用公钥。打开 IDEA 的「运行 → 编辑配置 → ServerApplication → 环境变量」，将下列值填写在本机运行配置中。应用私钥保存在本机。[支付宝开放平台沙箱](https://open.alipay.com/develop/sandbox/app)

| 环境变量 | 填写内容 |
| --- | --- |
| `ALIPAY_APP_ID` | 沙箱应用的 AppID。 |
| `ALIPAY_SELLER_ID` | 同一应用收款商户的 PID。 |
| `ALIPAY_PRIVATE_KEY` | 与已上传应用公钥配对的应用私钥，使用 PKCS#8，填写去掉 PEM 首尾行及换行的 Base64 内容。 |
| `ALIPAY_PUBLIC_KEY` | 沙箱平台提供的**支付宝公钥**，填写 Base64 内容，用来验证支付宝签名。 |
| `ALIPAY_NOTIFY_URL` | 支付宝可从公网访问的 HTTPS 完整回调地址，路径为 `/api/v1/payments/alipay/notify`。 |
| `ALIPAY_H5_URL` | 买家浏览器可访问的车主 H5 首页完整地址，使用付款前登录的同一站点，填到首页路径为止。服务会自动添加原订单参数。 |

重启 `ServerApplication`，在 H5 的「我的充电订单」打开待支付账单，点击「支付宝沙箱付款」，使用沙箱买家完成付款。回到订单页可点「查询支付结果」。入账后，车主订单和后台对应站点的「订单核账」都能看到商户支付单号、支付宝交易号和入账时间。未填写支付配置时，其他模块可正常使用，发起付款会提示收款配置尚未就绪。

## 在 H5 申请退款并在后台审核

1. 车主打开「我的充电订单」中的已付款账单，在「订单退款」填写金额和原因，点击「提交退款申请」。可申请金额会扣除已退、待审核和处理中的金额。
2. 运营商管理员进入本站「订单核账 → 待审核退款」，选择申请、填写审核意见，然后批准或驳回。驳回会释放本次占用的额度。站长可查看获授权站点的记录。
3. 批准后，系统使用原收款商户和原交易号向支付宝退款。车主和后台均可点击「刷新退款记录」查看结果。逐笔核对成功后会显示「已退款」及入账时间。退款沿用上节的支付宝沙箱配置。

## 配置和查看会员套餐

1. 在 IDEA 中用原配置重新构建并启动 `ServerApplication`，Flyway 会自动建表。用运营商管理员账号登录后台，进入「站点管理」，点相应运营商卡片上的「会员套餐」。
2. 点「新建套餐」，填写名称、价格、有效天数、权益说明和每次开通或续费赠送的积分（0–1000000 的整数，0 表示不赠送），保存并上架。调整赠分只对新购买单生效；若提示版本已更新，请先刷新再编辑。
3. 在车主 H5 的「站点目录」或「车主账户」点「会员套餐」，也可直接打开 `http://localhost:5174/#/membership-plans`。车主可以按运营商筛选。后台修改已上架套餐或将其下架后，点 H5 的「刷新」即可核对结果。点「购买或续费」可按当前版本创建购买单。

## 在 H5 购买和续费会员

要验证赠券，先在后台编辑套餐，勾选「付款确认后赠送一张站点券」，选本运营商已发布且营业的站点，填券名、面额或支付比例、最低消费和发券后有效天数，再保存。H5 刷新套餐可见新条款；已创建的购买单仍用下单时的条款。站点撤回或停业期间，H5 不再售卖关联套餐，但已建单的约定仍有效。

1. 在 IDEA 用原本机 MySQL 配置重新构建并启动 `ServerApplication`，Flyway 自动创建 `member_purchase`。选择已上架的会员套餐，登录车主账号后点「购买或续费」。购买单保留下单时的价格、期限和权益，运营商后续改价时这笔订单仍按原价支付。
2. 在购买单核对运营商、金额和有效天数，点「支付宝沙箱付款」。沿用充电支付的支付宝配置。付款后会返回原会员购买单，也可在「车主账户 → 我的会员 → 购买记录」打开订单核对付款结果。[支付宝沙箱配置](#在-idea-配置支付宝沙箱支付)
3. 在「我的会员」查看生效权益和到期时间。首次开通或到期后重新购买，从本地确认成功付款时开始计时。同一运营商的续费接在原期限后面，新套餐的权益从该段开始时生效。不同运营商独立计算。在「我的钱包 → 会员实付」可核对金额并返回原购买单。

会员赠券不计入积分余额。在已付款的会员购买单点「查看本单已赠的券」，可核对适用站点、门槛、有效期及是否已使用；从「我的券」可返回来源购买单，或查看抵扣的充电订单。续费从未来开始时也在本次付款确认时发券，不扣领券活动库存。

## 发布和查看会员等级说明

运营商管理员在「站点管理 → 本运营商 → 会员等级」添加等级。例如先填「基础 / 0」，再填「银卡 / 100」，分别写明说明后点「发布等级说明」。首级门槛必须为 0，后续按显示顺序严格递增。若另一位管理员抢先发布，页面会保留草稿；核对后点「读取最新版本」，确认放弃旧稿再编辑。移除全部等级并确认撤回后，H5 不再显示该运营商的旧说明。

车主从 H5 顶部「会员套餐 → 会员等级说明」进入，无需登录或购买套餐。支持查看全部或只看一家运营商。页面展示的是公开门槛，不是车主已取得的等级；发布或撤回不会改动积分、购买权益或赠券。[接口与发布示例](backend/README.md#运营商会员等级说明)

## 配置和查看会员成长值

运营商管理员进入「站点管理 → 本运营商 → 成长值规则」，填写每满 1 元实付所得的成长值（0–100 的整数）并发布。未配置或发布 0 时不发放；改规则只影响之后确认的充电付款。车主无需先买套餐，会员购买、积分和优惠券抵扣金额不计入成长值。

车主登录 H5 后打开「我的 → 我的成长值」，或从公开「会员等级说明」进入。可分运营商查看余额和每条记录对应的原订单。例如每满 1 元得 3 成长值：实付 5.46 元得 15；先退 0.20 元不变，再退 0.30 元扣回 3，退清余款后为 0。即使运营商已经暂停发放，退款仍按原单规则计算。可点「查看我的会员等级」保留运营商筛选。[接口、计算和退款口径](backend/README.md#会员充电成长值)

## 查看我的会员等级

在 H5 打开「我的 → 我的会员等级」，或从「会员等级说明」「我的成长值」进入。登录后返回所选运营商。每家分别显示说明版本、本人余额、当前等级和升到下一级还差多少；达到最高级后不再显示进度条。

例如门槛为「基础 0 / 白银 12 / 黄金 15」，成长值 15 时为黄金；退款后余额变为 12 时为白银，还差 3。后台若把白银门槛提高到 13，刷新后会显示基础，还差 1。没有成长流水按 0 判定；没有公开说明就不判级，撤回说明不会清空成长值。无需购买套餐，等级也不代表已获得付费权益。[接口及判定口径](backend/README.md#个人等级与升级进度)

## 在后台按等级查看会员列表

运营商管理员进入「站点管理 → 本运营商 → 会员列表」。建过本运营商充电单、会员购买单或有本运营商站点券的车主才会出现；同一人只列一行。只注册、只在别家消费的不显示。出现在这里不代表已付费开通会员。

选择「成长等级」筛选，再点「加载更多会员」续页。名单显示车主编号、脱敏手机号、该运营商的成长值和当前等级。同一车主在 H5「我的会员等级」选同一运营商，应看到相同等级和余额。未发布或撤回说明时显示「未判级」，余额保留；若翻页期间重新发布说明，后台提示并从全部等级的第一页重读。[接口与筛选口径](backend/README.md#运营商会员名单)

## 在后台核对会员消费

在「会员列表」找到车主，点该行「消费统计 → 查看」。充电实付、会员购买实付和成功退款分别显示金额和笔数。未付款单不计实付；同一单分两次退就算两笔。只有未付款单或未使用券的车主仍能打开统计，不会因为没有付款而从名单消失。

请让车主在 H5「钱包」选择**同一运营商**。顶部的实付、退款、优惠和净支出与后台一致；点「交易类型」可按充电实付、会员实付、原路退款逐笔核对。例如充电实付 5.46 元、会员购买实付 19.90 元，充电分两次共退 5.46 元，净支出为 19.90 元；账单抵扣的优惠不再减一次。[统计字段与权限](backend/README.md#运营商会员消费统计)

## 在 H5 查看会员积分

打开 H5「车主账户 → 我的会员积分」，也可从「我的会员」进入。余额按运营商分开显示。选择一家运营商可筛选流水，点击「查看来源订单」可核对原账单。

「会员购买赠分」是套餐约定的固定积分，与每元充电得分无关。例：下单时约定赠 25 分，付款前套餐改为赠 60 分，原单仍只赠 25 分；按新版再续费并付款后另赠 60 分，不必等续费权益开始。点击「查看会员购买单」可核对套餐版本、实付和赠分，再返回原运营商筛选。未确认付款不发分。

每笔明细显示原单规则版本及每满一元的分值。没有配置时每满 1 元得 1 分；若入账时的规则为每满一元得 3 分，实付 5.46 元得 15 分，退 0.20 元仍有 15 分，再退 0.30 元剩 12 分，退清后归零。退款成功才扣分，即使运营商已改规则、暂停发分或会员到期，也不改变原单分值。优惠抵扣、会员购买和不足一元的尾数不计入充电积分。[接口与规则](backend/README.md#会员充电积分)

## 在后台发布会员积分规则

运营商管理员登录，在「站点管理 → 本运营商 → 会员积分规则」查看当前规则和发布历史。点「发布新版本」，填写每满 1 元的分值（0–100 的整数，0 表示暂停），选择立即生效或指定北京时间；确认后不能修改或撤回。可以在一条预约规则生效前再发布立即规则，预约仍会按原定时间生效。多人同时发布时，若提示规则已更新，请先刷新并核对再发布。站长和其他运营商不能代为配置。

## 在 H5 查看我的钱包

重启业务服务 `ServerApplication`，打开车主 H5，点底部「钱包」查看本人充电交易和会员实付。也可以打开 `http://localhost:5174/#/wallet`，登录后会回到钱包。业务服务启动并完成迁移后即可查询历史流水。

选择运营商后，顶部会显示累计实付、优惠、退款和净支出（实付减去已入账退款）。下方可分别查看「充电实付」「会员实付」「优惠抵扣」「原路退款」。同一订单的多次退款逐笔显示，优惠按账单实际抵扣额计入。展开「流水信息」可核对支付单号、支付宝交易号、退款单号或优惠券。点「查看原订单」打开原充电账单或会员购买单，再点「返回我的钱包」可保留当前筛选。

## 运营商每日资金对账

1. 用运营商管理员账号登录后台，在「站点管理」点相应运营商卡片上的「每日资金对账」。选择北京时间交易日。站长通过获授权站点的「更多操作 → 站点资金对账」查看本站流水。
2. 从支付宝商户交易账单压缩包取出**交易明细 CSV**，选择该运营商当日文件，点「导入账单」。共享收款商户请先按运营商拆分；完全无法关联原订单的渠道单独显示给导入方的运营商管理员。支持 UTF-8、带 BOM 的 UTF-8 和 GB18030（含 GBK），每份最多 1 MiB、5000 笔。文件至少保留 `支付宝交易号`、`商户订单号`、`业务类型`、`订单金额（元）`、`退款批次号/请求号`、`完成时间` 六列。退款行填写**单笔**退款金额及退款请求号，完成时间用 `yyyy-MM-dd HH:mm:ss`。首行为表头，允许以 `#` 开头的账单注释。
3. 查看本地与渠道的收款、退款、净收款。运营商收款含充电和会员两类，「其中会员」列出会员金额和笔数。会员流水旁的「查看会员购买单」可核对购买时的价格、期限、权益、支付状态和交易号。勾选「仅看差异」，可查单边流水、金额、状态、原支付去向和日期不一致。点「查看原订单」打开该站点的原账单，在「查看差异」填写并保存处理说明。处理历史保留当时的金额、原因、操作人和时间。
4. 收到更正文件时，刷新页面后点「替换当日账单」。同一文件重复提交沿用原版本。付款按商户支付单号匹配，退款按每笔退款请求号匹配；更正后会重新核对，已处理的旧证据仍可在历史中查看。

## 查看财务日报、月报和导出 Excel

1. 在 IDEA 重新加载 Maven 依赖并重启业务服务 `ServerApplication`。后台「站点管理」里，运营商管理员点相应运营商卡片上的「财务报表」，站长点本站的「更多操作 → 站点财务报表」。本功能读取现有 V18 会员购买单及充电流水，沿用原本机数据库，无需建表。
2. 选择「日报」和交易日，或切换「月报」并选择月份。报表分别列出本地和渠道成功流水的收款、退款、笔数与净收款。月报按北京时间自然月列出每天的数据。比如显示「已导入 1 / 30 天」，渠道合计只含这一天，其他日期显示「待导入」。点某个交易日可核对当日逐笔流水和差异。
3. 点击「导出 Excel」，工作簿含「报表汇总」和「每日明细」。运营商报表在收款总额内单列会员收款和笔数，站点报表仅含本站流水。日期、统计范围和金额与同一时点的页面一致。更换账单或处理差异后，刷新页面或再次导出即可取得更新后的结果。

## 在已有 Apifox 项目更新接口

[原 Apifox 项目「星能充业务 API」](https://app.apifox.com/project/9099959) 的 `main` 分支已于 2026-12-01 同步至 V29。云端重新导出的 91 个 HTTP 操作、31 个中文分组均与[仓库 OpenAPI](backend/docs/openapi.json)逐项核对。要查看 V29，在「运营商会员名单」下打开「查看本运营商一位名单车主的累计消费」；接口使用后台令牌。

后续更新进入「项目设置 → 导入数据 → OpenAPI/Swagger」，选择已有模块，按 `Method & Path` 更新，保留已有目录，不删除未匹配资源。优先使用仓库 JSON。若使用 `http://localhost:8080/v3/api-docs` 或已有 URL 同步任务，先确认运行服务的接口与仓库版本一致：本次同步时该地址仍只返回 74 个操作。导入后从 `main` 导出全部 OpenAPI，按方法和路径核对，不把回执中的「修改」数当作项目总数。

仓库还附有 Postman v2.1 格式的站点权限回归集合，可在 Apifox 导入时选择 Postman 格式。该集合按固定的两家演示运营商和三个示例站点断言，适合只导入 `demo.sql` 和 `demo_admin.sql` 的专用测试库。集合变量 `baseUrl` 默认指向 `http://127.0.0.1:8080`。[接口与演示账号说明](backend/README.md) · [权限回归集合](backend/docs/站点权限回归.postman_collection.json) · [开发进度](backend/docs/后端开发进度.md)
