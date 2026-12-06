package com.donglin.tabletennis.booking.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 连场预订时段明细实体。
 *
 * @author donglin
 */
@Data
@TableName("booking_order_item")
public class BookingOrderItem {

    public static final String ITEM_LOCKED = "LOCKED";
    public static final String ITEM_RELEASED = "RELEASED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private Long userId;
    private Long slotId;
    private Long tableId;
    private LocalDate bookingDate;
    private Integer slotIndex;
    private BigDecimal price;
    private String itemStatus;
    private Long robotLimitSlotId;
}
