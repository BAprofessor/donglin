SET NAMES utf8mb4;

CREATE DATABASE IF NOT EXISTS donglin
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

USE donglin;

CREATE TABLE IF NOT EXISTS sys_user (
    id            BIGINT        PRIMARY KEY COMMENT '用户ID',
    username      VARCHAR(64)   NOT NULL COMMENT '登录用户名',
    phone         VARCHAR(20)   NOT NULL COMMENT '手机号',
    nickname      VARCHAR(64)   NOT NULL COMMENT '昵称',
    password_hash VARCHAR(128)  NOT NULL COMMENT 'SHA-256密码摘要',
    elo_score     INT           NOT NULL DEFAULT 1500 COMMENT '中国乒协业余积分',
    credit_score  INT           NOT NULL DEFAULT 100 COMMENT '守约信用分',
    balance       DECIMAL(10,2) NOT NULL DEFAULT 500.00 COMMENT '模拟账户余额',
    status        VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED',
    role          VARCHAR(20)   NOT NULL DEFAULT 'USER' COMMENT 'USER/ADMIN',
    create_time   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_username (username),
    UNIQUE KEY uk_phone (phone)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户与积分信用表';

CREATE TABLE IF NOT EXISTS venue (
    id          BIGINT       PRIMARY KEY COMMENT '球馆ID',
    name        VARCHAR(128) NOT NULL COMMENT '球馆名称',
    city        VARCHAR(64)  NOT NULL COMMENT '城市',
    address     VARCHAR(255) NOT NULL COMMENT '详细地址',
    open_time   TIME         NOT NULL DEFAULT '08:00:00' COMMENT '每日营业开始时间',
    close_time  TIME         NOT NULL DEFAULT '22:00:00' COMMENT '每日营业结束时间',
    robot_count INT          NOT NULL DEFAULT 2 COMMENT '共享发球机数量',
    status      VARCHAR(20)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/CLOSED',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='乒乓球馆表';

CREATE TABLE IF NOT EXISTS pingpong_table (
    id              BIGINT        PRIMARY KEY COMMENT '球台或附加资源ID',
    venue_id        BIGINT        NOT NULL COMMENT '所属球馆ID',
    table_no        VARCHAR(32)   NOT NULL COMMENT '球台编号(如01/02/ROBOT-1)',
    table_name      VARCHAR(64)   NOT NULL COMMENT '球台名称(如1号红双喜彩虹台)',
    table_type      VARCHAR(20)   NOT NULL COMMENT 'VIP_RAINBOW/NORMAL_TRAIN/ROBOT',
    base_slot_price DECIMAL(10,2) NOT NULL COMMENT '单半小时槽基础价格',
    total_stock     INT           NOT NULL DEFAULT 1 COMMENT '资源总库存(球台为1, 共享发球机逻辑台为N)',
    status          VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/MAINTENANCE',
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_venue_table_no (venue_id, table_no),
    KEY idx_venue_type (venue_id, table_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='球台与共享发球机资源表';

CREATE TABLE IF NOT EXISTS pingpong_table_slot (
    id              BIGINT        PRIMARY KEY COMMENT '槽位ID',
    venue_id        BIGINT        NOT NULL COMMENT '球馆ID',
    table_id        BIGINT        NOT NULL COMMENT '球台/资源ID',
    resource_type   VARCHAR(20)   NOT NULL DEFAULT 'TABLE' COMMENT 'TABLE-球台 / ROBOT-共享发球机',
    booking_date    DATE          NOT NULL COMMENT '预订日期',
    slot_index      TINYINT       NOT NULL COMMENT '全天第几个半小时槽(0~27, 对应BitMap位)',
    start_time      TIME          NOT NULL COMMENT '开始时间',
    end_time        TIME          NOT NULL COMMENT '结束时间',
    price           DECIMAL(10,2) NOT NULL COMMENT '单槽价格',
    booking_mode    VARCHAR(20)   NOT NULL DEFAULT 'NORMAL_SYNC' COMMENT 'NORMAL_SYNC / HOT_ASYNC',
    total_stock     INT           NOT NULL DEFAULT 1 COMMENT '总库存(球台为1, 共享发球机为N)',
    available_stock INT           NOT NULL DEFAULT 1 COMMENT '可用库存',
    status          VARCHAR(20)   NOT NULL DEFAULT 'AVAILABLE' COMMENT 'AVAILABLE/LOCKED/OFFLINE',
    version         INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_table_date_slot (table_id, booking_date, slot_index),
    KEY idx_venue_date_status (venue_id, booking_date, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='乒乓球台与发球机时间槽库存表';

CREATE TABLE IF NOT EXISTS booking_order (
    id           BIGINT        PRIMARY KEY COMMENT '订单ID',
    order_no     VARCHAR(32)   NOT NULL COMMENT '对外订单号',
    request_id   VARCHAR(64)   NOT NULL COMMENT '客户端幂等请求ID',
    user_id      BIGINT        NOT NULL COMMENT '下单用户ID',
    venue_id     BIGINT        NOT NULL COMMENT '球馆ID',
    order_type   VARCHAR(20)   NOT NULL COMMENT 'FULL_RENT-整租连场 / MATCH_PLAY-积分约球 / WAITLIST_TURN-候补转正',
    slot_count   INT           NOT NULL COMMENT '包含时间槽数量',
    total_amount DECIMAL(10,2) NOT NULL COMMENT '订单总金额',
    status       VARCHAR(30)   NOT NULL COMMENT 'PENDING_PAYMENT/MATCHING_PAID/BOOKED/TIMEOUT_CLOSED/USER_CANCELLED/UNFILLED_CANCELLED/COMPLETED',
    expire_time  DATETIME      NOT NULL COMMENT '支付或成局截止时间',
    version      INT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    create_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_order_no (order_no),
    UNIQUE KEY uk_request_id (request_id),
    KEY idx_user_status (user_id, status),
    KEY idx_status_expire (status, expire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预订主订单表';

CREATE TABLE IF NOT EXISTS booking_order_item (
    id                  BIGINT        PRIMARY KEY AUTO_INCREMENT,
    order_id            BIGINT        NOT NULL COMMENT '关联主订单ID',
    user_id             BIGINT        NULL COMMENT '冗余下单用户ID(用于资源限购唯一约束)',
    slot_id             BIGINT        NOT NULL COMMENT '关联时间槽ID',
    table_id            BIGINT        NOT NULL COMMENT '球台ID',
    booking_date        DATE          NOT NULL,
    slot_index          TINYINT       NOT NULL,
    price               DECIMAL(10,2) NOT NULL,
    item_status         VARCHAR(20)   NOT NULL DEFAULT 'LOCKED' COMMENT 'LOCKED/RELEASED',
    robot_limit_slot_id BIGINT        NULL COMMENT '发球机活跃占用槽位ID(仅ROBOT且LOCKED时等于slot_id，释放后置NULL)',
    UNIQUE KEY uk_user_robot_slot_active (user_id, robot_limit_slot_id),
    KEY idx_order_id (order_id),
    KEY idx_slot_id (slot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='连场预订时段明细表';

CREATE TABLE IF NOT EXISTS match_play_room (
    id              BIGINT   PRIMARY KEY COMMENT '约球室ID',
    host_order_id   BIGINT   NOT NULL COMMENT '发起人主订单ID',
    venue_id        BIGINT   NOT NULL,
    table_id        BIGINT   NOT NULL,
    booking_date    DATE     NOT NULL,
    start_time      DATETIME NOT NULL COMMENT '开球时间(用于计算开赛前2小时流局)',
    min_elo_score   INT      NOT NULL DEFAULT 0 COMMENT '最低乒乓球积分要求(如1500)',
    max_elo_score   INT      NOT NULL DEFAULT 3000 COMMENT '最高乒乓球积分要求(如1800)',
    target_players  TINYINT  NOT NULL DEFAULT 2 COMMENT '目标人数(单打2人/双打4人)',
    current_players TINYINT  NOT NULL DEFAULT 1 COMMENT '当前已报名人数',
    status          VARCHAR(20) NOT NULL DEFAULT 'MATCHING' COMMENT 'MATCHING/FORMED/UNFILLED_CANCELLED',
    abort_msg_sent  TINYINT  NOT NULL DEFAULT 0 COMMENT '流局延迟消息是否已投递(0否/1是, 应对RocketMQ 3天延迟上限)',
    version         INT      NOT NULL DEFAULT 0,
    create_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_host_order (host_order_id),
    KEY idx_venue_date_elo (venue_id, booking_date, status, min_elo_score, max_elo_score),
    KEY idx_abort_scan (status, abort_msg_sent, start_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='乒乓球积分约球拼台表';

CREATE TABLE IF NOT EXISTS match_play_participant (
    id             BIGINT        PRIMARY KEY AUTO_INCREMENT,
    room_id        BIGINT        NOT NULL COMMENT '约球室ID',
    user_id        BIGINT        NOT NULL COMMENT '参与用户ID',
    role           VARCHAR(16)   NOT NULL COMMENT 'HOST-发起人 / JOINER-加入球友',
    deposit_amount DECIMAL(10,2) NOT NULL COMMENT '支付押金/分摊金额',
    status         VARCHAR(20)   NOT NULL DEFAULT 'JOINED' COMMENT 'JOINED/REFUNDED',
    create_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_room_user (room_id, user_id),
    KEY idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='约球参与者明细表';

CREATE TABLE IF NOT EXISTS waitlist_order (
    id                 BIGINT        PRIMARY KEY,
    request_id         VARCHAR(64)   NOT NULL,
    user_id            BIGINT        NOT NULL,
    venue_id           BIGINT        NOT NULL,
    slot_id            BIGINT        NOT NULL COMMENT '候补的目标时间槽ID',
    active_key         BIGINT        NULL COMMENT 'WAITING时等于slot_id，非活跃置NULL以允许取消后重新候补',
    frozen_amount      DECIMAL(10,2) NOT NULL COMMENT '预冻结金额',
    status             VARCHAR(20)   NOT NULL DEFAULT 'WAITING' COMMENT 'WAITING/FULFILLED/EXPIRED/CANCELLED',
    fulfilled_order_id BIGINT        NULL COMMENT '转正后的正式订单ID',
    expire_time        DATETIME      NOT NULL COMMENT '截止候补时间(通常为开赛前1小时)',
    create_time        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_request_id (request_id),
    UNIQUE KEY uk_user_slot_active (user_id, active_key),
    KEY idx_slot_status (slot_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='热门球台候补排队表';

CREATE TABLE IF NOT EXISTS mq_consume_record (
    id             BIGINT      PRIMARY KEY AUTO_INCREMENT,
    consumer_group VARCHAR(64) NOT NULL COMMENT '消费者组名',
    business_key   VARCHAR(64) NOT NULL COMMENT '业务唯一键(如requestId / orderId_version)',
    topic          VARCHAR(64) NOT NULL,
    consume_status VARCHAR(30) NOT NULL COMMENT 'SUCCESS / ABORTED_BY_RECONCILE',
    create_time    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_group_bizkey (consumer_group, business_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='MQ消息消费幂等与对账拦截表';
