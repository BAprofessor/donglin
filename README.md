# 动邻 · 城市乒乓球馆连场预订与约球候补平台

> 一句话：把「同一张球台连续多个半小时时段一次订走」做成在高并发下**不超卖、不死锁、不丢单**的预订系统，并在其上加积分约球与候补自动递补。

`Java 21` · `Spring Boot 3.3` · `MySQL 8.4` · `Redis 7` · `RocketMQ 5` · `MyBatis-Plus` · `Vue 3 + Vite + Element Plus`

---

## 1. 业务场景

一个场馆有若干乒乓球台，营业时间 08:00–22:00，每张台按 **30 分钟**切成 **28 个时间槽**。用户的核心诉求不是「订一个槽」，而是「订连续两小时」，也就是一次锁定 **4 个连续槽**。这带来三个真实问题：

- **连场下单会死锁**：一次要锁多个槽，两个请求即使订的是同一批槽，只要加锁顺序不同（一个先锁后段的槽、另一个先锁前段的），就会互相等待。
- **热点时段库存会被击穿**：晚 7 点场地开售瞬间的并发，直接打 MySQL 行锁必然排队拖垮响应。
- **扣库存与下单不是原子的**：Redis 扣成功、进程挂了、MQ 没发出去，就会出现「卖掉了但没订单」的少卖。

项目围绕这三点做了完整设计，并顺带实现了积分分级约球（含开赛前 2 小时自动流局退款）和候补队列自动递补。

## 2. 技术栈

| 层次 | 选型 |
|---|---|
| 后端 | Java 21、Spring Boot 3.3.10、MyBatis-Plus、Springdoc OpenAPI |
| 存储 | MySQL 8.4（10 张业务表）、Redis 7（BitMap / Lua / ZSet / 幂等键 / 限流） |
| 消息 | RocketMQ 5（普通消息、顺序消息、任意时间定时消息） |
| 前端 | Vue 3.5、Vite 6、Element Plus 2.9、Axios（5 个视图、单页工作台） |
| 部署 | Docker Compose（MySQL + Redis + NameServer + Broker + 后端 + Nginx 前端） |

规模：76 个 Java 类、7 个 Controller / 39 个接口、10 张表、9 个测试类。

## 3. 系统结构

```mermaid
flowchart LR
    U[浏览器<br/>Vue3 工作台] -->|/api 反向代理| N[Nginx<br/>:8088]
    N --> B[Spring Boot<br/>:8082]
    B --> M[(MySQL 8.4<br/>订单与流水)]
    B --> R[(Redis 7<br/>BitMap / 预扣 / 候补)]
    B --> Q[RocketMQ 5<br/>削峰 / 定时 / 顺序]
    T[定时补偿任务] --> B
    T --> R
    T --> M
```

后端按业务域分包：`slot`（时间槽与位图检索）、`booking`（连场下单）、`cache`（Redis Lua 库存）、`waitlist`（候补）、`matchplay`（积分约球）、`task`（定时补偿）、`mq`（消息生产与幂等消费）、`auth`（登录与限流）、`admin`（运营后台）。

## 4. 五个核心工程问题与解法

### 4.1 连场交叉下单死锁 → 用「顺序」在数学上消除

**做法**：所有连场请求在入口统一 `normalizeAndSortSlotIds()` 去重并按 `slotId` **严格升序**排列，落到一条批量条件更新 SQL 上，再校验 `affectedRows` 是否严格等于槽位数量，不等就整体回滚。

- 所有事务以完全相同的顺序申请行锁，不存在「A 等 B、B 等 A」的环形等待，死锁从根上消失，不需要重试机制兜底。
- 单条 SQL 完成多槽扣减，避免 N 次往返；`affectedRows` 校验同时兼作「部分成功」的防御。
- 代码：`booking/BookingCoreService.java`（`batchDeductStock` 与 `affectedRows` 校验）

### 4.2 热点时段库存击穿 → Redis Lua 原子预扣 + RocketMQ 异步落单

**做法**：对外只有一个入口 `POST /api/bookings`，由 `BookingRouterService` 按时间槽的 `bookingMode` 自动分流：

- `NORMAL_SYNC`：直接走上面的事务落单，强一致、响应即时。
- `HOT_ASYNC`：先在 Redis 用 Lua 脚本做**「全有或全无」**的多槽预扣，返回 `requestId` 后由 RocketMQ 异步落库，接口立即返回受理状态，前端轮询 `/api/bookings/status/{requestId}`。

Lua 脚本（`resources/lua/slot_pre_deduct.lua`）三件事在一个原子执行单元内完成：`requestId` 幂等检查（重复请求直接返回 0，不会重复扣）、逐槽校验库存（任一不足立即返回负数下标，一个都不扣）、全部通过后统一 `DECR` 并写入预扣流水。库存键按 `venueId` 做 HashTag 路由，保证同场馆键落在同一分片。

### 4.3 扣减成功但订单丢失（少卖）→ 预扣流水反向扫描 + 幂等表抢占

这是 4.2 引入异步后的必然后果：Lua 扣成功，但 JVM 在发 MQ 之前崩溃，库存白扣了。

**做法**：`PreDeductReconcileTask` 每 30 秒扫描存活超过 **45 秒**（可配 `donglin.reconcile.orphan-threshold-seconds`）的孤儿预扣流水——订单表中不存在对应记录，说明 MQ 那一环断了——于是：

1. 先往 `mq_consume_record` 抢占唯一索引，写入 `ABORTED_BY_RECONCILE` 状态；
2. 再幂等回补 Redis 库存。

抢锁这一步是关键：它把「对账」和「迟到的 MQ 消息」放在同一个唯一索引上竞争，谁先写入谁赢。于是本轮对账赢了，迟到消息就会被幂等消费判定为已处理而丢弃，不会二次落单造成超卖；反过来 MQ 先到，本轮对账也不会误回补（`slot_compensate.lua` + `uk_group_bizkey` 唯一键）。

### 4.4 可用性检索 → Redis BitMap 位运算，一次 Pipeline 拿全馆时间轴

**做法**：每张球台每天对应一个 28 位状态字，用 `BITFIELD key GET u28 0` 一次读出全部槽位占用情况，Redis 的大端 u28 通过 `SlotBitmapMath.fromRedisU28()` 转成 Java 低位对齐的 int，之后查询就退化成位运算：

- 查「我这 4 个连续槽都空吗」：构造掩码 `((1 << 4) - 1) << startSlot`，判定 `(state & mask) == 0`。
- 查「整个晚上哪几张台有 2 小时以上连续空档」：滑动窗口逐位扫描，纯 CPU 运算，无 SQL。

多张球台的时间轴用 `executePipelined` 一次批量取回，避免 N 次往返。位图由 `BitmapReconcileTask` 每 5 分钟按数据库真实订单全量校准，兜住任何位图与库表不一致。

### 4.5 候补递补与约球流局 → ZSet 排队 + 顺序消息 + 两级延迟补偿

**候补**：ZSet 的 score 为 `入队时间戳 − 信用分 × 权重`（`waitlist/WaitlistScoreCalculator.java`），既保证先来先得，又让高信用用户获得有限的插队能力。订单退订、关单、流局时向 `DONGLIN_WAITLIST_TOPIC` 发送**以 `slotId` 为 ShardingKey 的顺序消息**，消费端用 `ZPOPMIN`（`waitlist_pop_one.lua`）取队首自动过户，取不到才把库存归还公海池。

**约球**：发起时校验发起人积分是否落在设定区间内（业余积分分级准入），发起人全额预付场费锁定球台；满员用条件更新成局，避免并发超员。

**流局**：RocketMQ 定时消息有 72 小时上限，而球局可能开在更远。因此 48 小时内开赛的直接投递定时流局消息，超过 48 小时的先登记、由 `MatchAbortDispatchTask` 在进入 48 小时窗口后补发；开赛前 2 小时仍未成局，自动全额退款并释放球台。

## 5. 关键设计取舍

**为什么鉴权不用 JWT？** token 是随机 UUID，存在 Redis 里并设 24h TTL（`auth/AuthService.java`）。业务上需要「立即失效」（改密码、后台封禁），JWT 无状态反而要额外维护黑名单，不划算。代价是每次请求多一次 Redis 查询，这里可以接受。

**为什么位图只做检索、库存另用 String 计数？** 位图表达的是「占用状态」，适合读多写少的查询；扣减需要「多槽原子、可回滚、带流水」，用 `DECR` 计数键 + Lua 更直接。两者职责分离，位图坏了有 5 分钟校准兜底，不影响下单。

**为什么热点走异步而不是「都同步 + 重试」？** 死锁可以靠排序消除，但热点时段的瓶颈是行锁排队本身。异步把「抢资格」压到 Redis 单线程里完成，数据库只承接已确认的订单，写成削峰。

**限流为什么也自己写？** `@RateLimit` 注解 + Redis Lua `INCR`/`EXPIRE` 原子计数（`auth/RateLimitInterceptor.java`），十几行足够，不为一个注解引入整套网关或 Sentinel。

## 6. 目录结构

```
src/main/java/com/donglin/tabletennis/
├── slot/        时间槽、BitMap 检索（BitMap / 窗口 / 时间轴接口）
├── booking/     连场下单：路由分流、同步落单、状态查询
├── cache/       Redis Lua 库存预扣与补偿
├── waitlist/    候补 ZSet 排队与自动递补
├── matchplay/   积分约球、成局、流局退款
├── task/        预扣对账、位图校准、流局补发、候补过期
├── mq/          RocketMQ 生产、幂等消费记录
├── auth/        注册登录、拦截器、注解限流
├── admin/       运营后台：看板、订单、球台、放号
└── common/      统一响应、异常与错误码
src/main/resources/lua/   预扣 / 补偿 / 候补出队脚本
frontend/                 Vue 3 工作台（预订、约球广场、我的订单、个人中心、管理台）
```

## 7. 数据库设计（10 张表）

| 分组 | 表 |
|---|---|
| 账号 | `sys_user` |
| 场馆 | `venue`、`pingpong_table`、`pingpong_table_slot` |
| 预订 | `booking_order`、`booking_order_item` |
| 约球 | `match_play_room`、`match_play_participant` |
| 候补 | `waitlist_order` |
| 基础设施 | `mq_consume_record`（消费幂等 + 对账拦截，唯一键 `(consumer_group, business_key)`） |

## 8. 接口概览（39 个，摘核心）

| 模块 | 端点 |
|---|---|
| 鉴权 | `POST /api/auth/login`、`/register`、`GET /api/auth/me` |
| 时间槽 | `GET /api/slots/available/exact`、`/available/window`、`/timeline`、`/grid` |
| 预订 | `POST /api/bookings`、`GET /api/bookings/status/{requestId}`、`/{orderId}/pay`、`/{orderId}/cancel` |
| 约球 | `POST /api/matchplay/rooms`、`POST /api/matchplay/rooms/{roomId}/join` |
| 候补 | `POST /api/waitlist`、`GET /api/waitlist/rank/{slotId}` |
| 运营 | `GET /api/admin/dashboard`、`/orders`、`PUT /api/admin/tables/{tableId}` |

## 9. 快速启动

### 方式一：Docker Compose（一条命令起全套）

```bash
docker compose build
docker compose up -d
```

- 前端（Nginx）：`http://127.0.0.1:8088/`
- 后端 API：`http://127.0.0.1:8082/`，接口文档：`http://127.0.0.1:8082/swagger-ui/index.html`
- 编排包含 `rmq-init` 一次性容器，自动创建三个业务 Topic（8 队列）
- `docker compose down` 停止（保留数据卷），`down -v` 连同数据一起清理

> 演示账号仅存在于本地初始化数据：管理员 `admin / 123456`，球友 `alice`、`bob`、`carol`、`dave`、`eve`（密码同为 `123456`）。生产部署请自行初始化账号。

### 方式二：本地源码

1. 执行 `src/main/resources/db/schema.sql` 与 `data.sql` 建表灌数据。
2. 复制 `src/main/resources/application-local.yml.example` 为 `application-local.yml` 填本机 MySQL 账号（该文件已在 `.gitignore` 中，不会提交），或用环境变量 `DONGLIN_DB_USERNAME` / `DONGLIN_DB_PASSWORD`。
3. 起 Redis（6379）与 RocketMQ（NameServer 9876，Broker 需开 `timerWheelEnable=true`、`autoCreateTopicEnable=true`）。
4. `mvn spring-boot:run` → 后端 8082。
5. 前端：`cd frontend && npm install && npm run dev` → `http://127.0.0.1:5173`（自动代理 `/api` 到 8082）。

## 10. 测试

```bash
mvn clean test                                  # 8 个单元测试类，不依赖任何中间件
```

覆盖点包括：位图位运算与 u28 转换（`SlotBitmapMathTest`）、候补排队公式（`WaitlistScoreCalculatorTest`）、下单路由分流（`BookingRouterServiceTest`）、场馆缓存（`VenueCacheServiceTest`）、约球准入（`MatchPlayServiceTest`）、雪花 ID（`SnowflakeIdGeneratorTest`），以及鉴权与后台服务。

真实中间件全链路并发验证（MySQL + Redis + RocketMQ 就绪后）：

```bash
DONGLIN_IT_ENABLED=true mvn test -Dtest=DonglinEndToEndConcurrencyIT
```

集成测试默认不执行，避免常规构建依赖外部基础设施。

## 11. 已知边界

- 定时补偿依赖单实例 `@Scheduled`，多实例部署需要加分布式锁（ShedLock 之类）才能避免重复扫描。
- 位图校准是「最终一致」而非实时一致，5 分钟窗口内的脏位图由查询侧二次校验数据库兜底。
- 支付走站内余额扣减（`sys_user.balance`，建表注释即「模拟账户余额」），没有接入真实支付渠道，退款同理。
- 无消息堆积监控与告警，生产化需要补 RocketMQ 消费位点与死信告警。
