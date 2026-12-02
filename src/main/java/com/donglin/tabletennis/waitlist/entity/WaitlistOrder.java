package com.donglin.tabletennis.waitlist.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 热门球台候补排队单实体。
 *
 * @author donglin
 */
@Data
@TableName("waitlist_order")
public class WaitlistOrder {

    public static final String STATUS_WAITING = "WAITING";
    public static final String STATUS_FULFILLED = "FULFILLED";
    public static final String STATUS_EXPIRED = "EXPIRED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId
    private Long id;
    private String requestId;
    private Long userId;
    private Long venueId;
    private Long slotId;
    /** WAITING 时等于 slotId，非活跃状态置为 NULL（配合唯一索引允许取消后重新排队）。 */
    private Long activeKey;
    private BigDecimal frozenAmount;
    private String status;
    private Long fulfilledOrderId;
    private LocalDateTime expireTime;
    private LocalDateTime createTime;
}
