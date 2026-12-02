package com.donglin.tabletennis.cache;

import java.time.LocalDate;

/**
 * Redis Key 全景规范（严格对齐动邻.md 5.1 规范）。
 *
 * @author donglin
 */
public final class RedisKeyConstants {

    private RedisKeyConstants() {
    }

    /** 单张球台全天 28 个半小时槽位占用 BitMap。 */
    public static String bitmapTableKey(long venueId, LocalDate date, long tableId) {
        return "donglin:bitmap:table:" + venueId + ":" + date + ":" + tableId;
    }

    /** 黄金放号时段槽位库存（{venueId} HashTag 保证同馆落同一分片）。 */
    public static String slotStockKey(long venueId, long slotId) {
        return "donglin:slot:stock:{" + venueId + "}:" + slotId;
    }

    /** 异步预订处理进度（{venueId} HashTag）。 */
    public static String bookingReqKey(long venueId, String requestId) {
        return "donglin:booking:req:{" + venueId + "}:" + requestId;
    }

    /** 预扣库存流水账本（{venueId} HashTag）。 */
    public static String preDeductLogKey(long venueId) {
        return "donglin:pre_deduct:log:{" + venueId + "}";
    }

    /** 热门球台候补排队池 ZSet。 */
    public static String waitlistKey(long slotId) {
        return "donglin:waitlist:" + slotId;
    }

    /** 球馆与球台配置详情缓存。 */
    public static String venueDetailKey(long venueId) {
        return "donglin:venue:detail:" + venueId;
    }

    /** 登录令牌。 */
    public static String authTokenKey(String token) {
        return "donglin:auth:token:" + token;
    }

    /** 接口限流计数。 */
    public static String rateLimitKey(String scope, String identity) {
        return "donglin:ratelimit:" + scope + ":" + identity;
    }
}
