package com.donglin.tabletennis.booking.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 连场预订时段明细 Mapper。
 *
 * @author donglin
 */
public interface BookingOrderItemMapper extends BaseMapper<BookingOrderItem> {

    @Update("UPDATE booking_order_item SET item_status = 'RELEASED', robot_limit_slot_id = NULL WHERE order_id = #{orderId} AND item_status = 'LOCKED'")
    int releaseItemsByOrderId(@Param("orderId") Long orderId);
}
