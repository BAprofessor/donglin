package com.donglin.tabletennis.booking;

/**
 * 异步预订请求与 Redis 预扣进度常量。
 *
 * @author donglin
 */
public final class BookingProgressConstants {

    public static final String FIELD_STATUS = "status";
    public static final String FIELD_ORDER_ID = "orderId";
    public static final String FIELD_REASON = "reason";

    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_NOT_FOUND = "NOT_FOUND";

    private BookingProgressConstants() {
    }
}
