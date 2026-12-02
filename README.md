# 动邻 —— 城市乒乓球馆连场预订与智能约球候补平台

> Java 21 / Spring Boot 3.3 / MySQL 8.4 / Redis 7 / RocketMQ 5 高并发与分布式一致性实践项目

## 1. 核心工程亮点

1. **Redis BitMap + 位运算极速检索（`slot`）**：全天 08:00–22:00 切分为 28 个半小时槽位，通过 Pipeline + `BITFIELD GET u28 0` 一次性拉取全馆球台时间轴，用按位与 `(state & mask) == 0` 与滑动窗口位运算秒级筛选连续空闲球台，并由每 5 分钟定时任务全量校准。
2. **连场组合原子预扣与防死锁（`booking` / `cache`）**：
   - 统一入口 `POST /api/bookings` 自动按 `NORMAL_SYNC` / `HOT_ASYNC` 策略路由；
   - 热点时段采用 Redis Lua 多时段“全有或全无”原子预扣 + 预扣流水账本落盘；
   - 数据库层强制 `slotId` 严格升序排列 + 单 SQL 批量条件更新 + `affectedRows` 校验，数学层面消除连场交叉加锁死锁。
3. **预扣流水反向扫描回补（`task`）**：每 30 秒扫描存活超 45 秒的孤儿预扣流水，先抢占 `mq_consume_record` 唯一索引（`ABORTED_BY_RECONCILE`）再幂等回补 Redis 库存，彻底解决“Lua 扣减成功但 JVM 崩溃未发出 MQ 导致少卖”以及“回补后迟到消息二次落单导致超卖”。
4. **积分分级约球与自动流局（`matchplay`）**：中国乒协业余积分区间准入校验 + 并发条件更新成局；发起人全额预付锁定球台，结合 RocketMQ 任意时间定时消息 + 二级补偿扫描（解决 72 小时延迟上限），开赛前 2 小时未成局自动全额退款并释放球台。
5. **ZSet 候补队列顺序自动递补（`waitlist`）**：按 `timestamp - creditScore * 10` 排队，退订/关单/流局时向 `DONGLIN_WAITLIST_TOPIC` 发送以 `slotId` 为 ShardingKey 的顺序消息，单线程 `ZPOPMIN` 自动过户转正，队列为空时才归还公海池。

## 2. Docker Compose 一键启动（推荐）

项目提供完整容器化编排（`donglin-web` Nginx 前端 + `donglin-backend` Spring Boot API + `donglin-mysql` + `donglin-redis` + `donglin-rmqnamesrv`/`donglin-rmqbroker`）：

```powershell
docker compose build
docker compose up -d
```
- **前端界面（Nginx 容器）**：`http://127.0.0.1:8088/`
- **Swagger / OpenAPI 文档**：`http://127.0.0.1:8088/swagger-ui.html`（或直连 `http://127.0.0.1:8082/swagger-ui.html`）
- **测试账号**：`alice` / `bob` / `carol` / `dave` / `eve`，密码均为 `123456`
- **停止并清理容器**：`docker compose down`（保留数据卷）或 `docker compose down -v`

## 3. 本地源码开发启动指南

### 2.1 初始化 MySQL 8.4
执行建表与演示数据脚本：
- [schema.sql](src/main/resources/db/schema.sql)
- [data.sql](src/main/resources/db/data.sql)

复制 `src/main/resources/application-local.yml.example` 为 `src/main/resources/application-local.yml`，填入本机 MySQL 账号密码（或设置环境变量 `DONGLIN_DB_USERNAME` / `DONGLIN_DB_PASSWORD`）。

### 2.2 确保 Redis 7 与 RocketMQ 5 运行
- Redis：`127.0.0.1:6379`
- RocketMQ NameServer：`127.0.0.1:9876`（Broker 开启 `timerWheelEnable=true` 与 `autoCreateTopicEnable=true`）

建议预先创建业务 Topic（尤其是 `DONGLIN_WAITLIST_TOPIC` 配置 8 队列以充分发挥顺序消费分区并发）：
```bash
sh mqadmin updateTopic -n 127.0.0.1:9876 -c DefaultCluster -t DONGLIN_BOOKING_TOPIC -r 8 -w 8
sh mqadmin updateTopic -n 127.0.0.1:9876 -c DefaultCluster -t DONGLIN_DELAY_TOPIC -r 8 -w 8
sh mqadmin updateTopic -n 127.0.0.1:9876 -c DefaultCluster -t DONGLIN_WAITLIST_TOPIC -r 8 -w 8
```

### 2.3 启动后端与前端托管说明
```powershell
mvn spring-boot:run
```
- 后端 API 默认端口：`8082`（Swagger / OpenAPI 文档：`http://127.0.0.1:8082/swagger-ui.html`）
- 前端采用 **前后端分离 + Nginx 独立托管**（Docker 容器 `donglin-web` 监听 `8088`，反向代理 `/api/`、`/swagger-ui`、`/v3/api-docs` 至后端 `8082`）：`http://127.0.0.1:8088/`
- 测试账号：`alice` / `bob` / `carol` / `dave` / `eve`，密码均为 `123456`。

### 2.4 前端开发与 Nginx 打包
前端工程位于 `frontend/`（Vue 3 + Vite + JavaScript + Element Plus）：
```powershell
cd frontend
npm install
npm run dev    # 访问 http://127.0.0.1:5173（自动代理 /api 到 8082）
npm run build  # 构建生产静态资源至 frontend/dist/（供 Nginx 托管）
```

## 3. 测试与高并发验证

- **运行纯单元测试**（无需外部中间件）：
```powershell
mvn clean test
```
- **运行真环境全链路高并发集成测试**（需 MySQL 8.4 + Redis 7 + RocketMQ 5 就绪）：
```powershell
$env:DONGLIN_IT_ENABLED="true"
mvn test -Dtest=DonglinEndToEndConcurrencyIT
```
