package com.donglin.tabletennis.cache;

import java.time.LocalDate;

/**
 * Redis Key 全景规范（{venueId} HashTag 保证同场馆键落同一分片）。
 */
public final class RedisKeyConstants {

    private RedisKeyConstants() {}

    public static String bitmapTableKey(long venueId, LocalDate date, long tableId) {
        return "donglin:bitmap:table:" + venueId + ":" + date + ":" + tableId;
    }

    public static String slotStockKey(long venueId, long slotId) {
        return "donglin:slot:stock:{" + venueId + "}:" + slotId;
    }

    public static String slotMetaKey(long slotId) {
        return "donglin:slot:meta:" + slotId;
    }

    public static String bookingReqKey(long venueId, String requestId) {
        return "donglin:booking:req:{" + venueId + "}:" + requestId;
    }

    public static String preDeductLogKey(long venueId) {
        return "donglin:pre_deduct:log:{" + venueId + "}";
    }

    public static String waitlistKey(long slotId) {
        return "donglin:waitlist:" + slotId;
    }

    public static String venueDetailKey(long venueId) {
        return "donglin:venue:detail:" + venueId;
    }

    public static String authTokenKey(String token) {
        return "donglin:auth:token:" + token;
    }

    public static String rateLimitKey(String scope, String identity) {
        return "donglin:ratelimit:" + scope + ":" + identity;
    }

    public static String robotUserLimitKey(long venueId, long slotId) {
        return "donglin:robot:limit:{" + venueId + "}:" + slotId;
    }

    public static String slotAutoGenerateLockKey(long venueId, LocalDate date) {
        return "donglin:lock:slot_gen:" + venueId + ":" + date;
    }
}
