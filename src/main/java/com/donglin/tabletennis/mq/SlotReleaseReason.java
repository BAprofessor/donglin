package com.donglin.tabletennis.mq;

/**
 * 球台槽位释放事件原因常量。
 *
 * @author donglin
 */
public final class SlotReleaseReason {

    public static final String USER_CANCELLED = "USER_CANCELLED";
    public static final String TIMEOUT_CLOSED = "TIMEOUT_CLOSED";
    public static final String MATCH_ABORT = "MATCH_ABORT";

    private SlotReleaseReason() {
    }
}
