SET NAMES utf8mb4;

USE donglin;

-- 测试球馆
INSERT IGNORE INTO venue (id, name, city, address, open_time, close_time, robot_count, status)
VALUES (1, '动邻乒乓球俱乐部·CBD旗舰店', '北京', '朝阳区建国路88号SOHO现代城B1层', '08:00:00', '22:00:00', 3, 'OPEN');

-- 测试球台与共享发球机（密码 123456 的 SHA-256 见下方用户表）
INSERT IGNORE INTO pingpong_table (id, venue_id, table_no, table_name, table_type, base_slot_price, total_stock, status)
VALUES
    (1, 1, '01', '1号红双喜彩虹VIP台', 'VIP_RAINBOW', 40.00, 1, 'ACTIVE'),
    (2, 1, '02', '2号红双喜彩虹VIP台', 'VIP_RAINBOW', 40.00, 1, 'ACTIVE'),
    (3, 1, '03', '3号双鱼比赛训练台', 'NORMAL_TRAIN', 25.00, 1, 'ACTIVE'),
    (4, 1, '04', '4号双鱼比赛训练台', 'NORMAL_TRAIN', 25.00, 1, 'ACTIVE'),
    (100, 1, 'ROBOT-POOL', '智能共享发球机(全馆3台)', 'ROBOT', 15.00, 3, 'ACTIVE');

-- 管理员与5位测试球友（演示密码统一为 123456，SHA-256 = 8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92）
INSERT IGNORE INTO sys_user (id, username, phone, nickname, password_hash, elo_score, credit_score, balance, status, role)
VALUES
    (1000, 'admin', '13800000000', '球馆管理员',   '8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92', 1800, 120, 9999.00, 'ACTIVE', 'ADMIN'),
    (1001, 'alice', '13800001001', '直拍横打小王', '8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92', 1650, 110, 1000.00, 'ACTIVE', 'USER'),
    (1002, 'bob',   '13800001002', '弧圈机器老李', '8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92', 1700, 120, 1000.00, 'ACTIVE', 'USER'),
    (1003, 'carol', '13800001003', '削球防守小陈', '8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92', 1400, 100, 1000.00, 'ACTIVE', 'USER'),
    (1004, 'dave',  '13800001004', '长胶怪球手老赵', '8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92', 1850, 105, 1000.00, 'ACTIVE', 'USER'),
    (1005, 'eve',   '13800001005', '反手拧拉小周', '8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92', 1600, 115, 1000.00, 'ACTIVE', 'USER');
