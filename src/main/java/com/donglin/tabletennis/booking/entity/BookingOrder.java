package com.donglin.tabletennis.booking.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 预订主订单实体。
 *
 * @author donglin
 */
@Data
@TableName("booking_order")
public class BookingOrder {

    public static final String TYPE_FULL_RENT = "FULL_RENT";
    public static final String TYPE_MATCH_PLAY = "MATCH_PLAY";
    public static final String TYPE_WAITLIST_TURN = "WAITLIST_TURN";

    public static final String STATUS_PENDING_PAYMENT = "PENDING_PAYMENT";
    public static final String STATUS_MATCHING_PAID = "MATCHING_PAID";
    public static final String STATUS_BOOKED = "BOOKED";
    public static final String STATUS_TIMEOUT_CLOSED = "TIMEOUT_CLOSED";
    public static final String STATUS_USER_CANCELLED = "USER_CANCELLED";
    public static final String STATUS_UNFILLED_CANCELLED = "UNFILLED_CANCELLED";
    public static final String STATUS_COMPLETED = "COMPLETED";

    @TableId
    private Long id;
    private String orderNo;
    private String requestId;
    private Long userId;
    private Long venueId;
    private String orderType;
    private Integer slotCount;
    private BigDecimal totalAmount;
    private String status;
    private LocalDateTime expireTime;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
