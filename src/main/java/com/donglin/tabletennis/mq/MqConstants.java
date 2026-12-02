package com.donglin.tabletennis.mq;

/**
 * RocketMQ Topic / Tag / ConsumerGroup 规划常量（严格对齐动邻.md 5.2）。
 *
 * @author donglin
 */
public final class MqConstants {

    private MqConstants() {
    }

    public static final String DONGLIN_BOOKING_TOPIC = "DONGLIN_BOOKING_TOPIC";
    public static final String DONGLIN_DELAY_TOPIC = "DONGLIN_DELAY_TOPIC";
    public static final String DONGLIN_WAITLIST_TOPIC = "DONGLIN_WAITLIST_TOPIC";

    public static final String TAG_HOT_CREATE = "HOT_CREATE";
    public static final String TAG_ORDER_TIMEOUT = "ORDER_TIMEOUT";
    public static final String TAG_MATCH_ABORT = "MATCH_ABORT";
    public static final String TAG_SLOT_RELEASED = "SLOT_RELEASED";

    public static final String DEST_HOT_CREATE = DONGLIN_BOOKING_TOPIC + ":" + TAG_HOT_CREATE;
    public static final String DEST_ORDER_TIMEOUT = DONGLIN_DELAY_TOPIC + ":" + TAG_ORDER_TIMEOUT;
    public static final String DEST_MATCH_ABORT = DONGLIN_DELAY_TOPIC + ":" + TAG_MATCH_ABORT;
    public static final String DEST_SLOT_RELEASED = DONGLIN_WAITLIST_TOPIC + ":" + TAG_SLOT_RELEASED;

    public static final String GROUP_BOOKING = "donglin-booking-consumer-group";
    public static final String GROUP_ORDER_TIMEOUT = "donglin-order-timeout-consumer-group";
    public static final String GROUP_MATCH_ABORT = "donglin-match-abort-consumer-group";
    public static final String GROUP_WAITLIST = "donglin-waitlist-consumer-group";
}
