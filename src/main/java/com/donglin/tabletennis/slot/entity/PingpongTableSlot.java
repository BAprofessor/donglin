package com.donglin.tabletennis.slot.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 乒乓球台与共享发球机时间槽库存实体。
 *
 * @author donglin
 */
@Data
@TableName("pingpong_table_slot")
public class PingpongTableSlot {

    public static final String RESOURCE_TABLE = "TABLE";
    public static final String RESOURCE_ROBOT = "ROBOT";

    public static final String MODE_NORMAL_SYNC = "NORMAL_SYNC";
    public static final String MODE_HOT_ASYNC = "HOT_ASYNC";

    public static final String STATUS_AVAILABLE = "AVAILABLE";
    public static final String STATUS_LOCKED = "LOCKED";
    public static final String STATUS_OFFLINE = "OFFLINE";

    @TableId
    private Long id;
    private Long venueId;
    private Long tableId;
    private String resourceType;
    private LocalDate bookingDate;
    private Integer slotIndex;
    private LocalTime startTime;
    private LocalTime endTime;
    private BigDecimal price;
    private String bookingMode;
    private Integer totalStock;
    private Integer availableStock;
    private String status;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
