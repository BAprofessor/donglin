package com.donglin.tabletennis.booking.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

/**
 * 连场预订时段明细 Mapper。
 *
 * @author donglin
 */
public interface BookingOrderItemMapper extends BaseMapper<BookingOrderItem> {

    @Update("UPDATE booking_order_item SET item_status = 'RELEASED', robot_limit_slot_id = NULL WHERE order_id = #{orderId} AND item_status = 'LOCKED'")
    int releaseItemsByOrderId(@Param("orderId") Long orderId);

    @Select("""
            SELECT COUNT(1) FROM (
                SELECT i.id
                FROM booking_order_item i
                INNER JOIN booking_order o ON i.order_id = o.id
                WHERE i.slot_id = #{slotId}
                  AND i.item_status = 'LOCKED'
                  AND o.user_id = #{userId}
                  AND o.status IN ('PENDING_PAYMENT', 'MATCHING_PAID', 'BOOKED')
                UNION ALL
                SELECT i.id
                FROM booking_order_item i
                INNER JOIN match_play_room r ON i.order_id = r.host_order_id
                INNER JOIN match_play_participant p ON p.room_id = r.id
                WHERE i.slot_id = #{slotId}
                  AND i.item_status = 'LOCKED'
                  AND r.status IN ('MATCHING', 'FORMED')
                  AND p.user_id = #{userId}
                  AND p.status = 'JOINED'
            ) t
            """)
    long countActiveUserHoldingSlot(@Param("userId") Long userId, @Param("slotId") Long slotId);

    @Select("""
            SELECT DISTINCT slot_id FROM (
                SELECT i.slot_id
                FROM booking_order_item i
                INNER JOIN booking_order o ON i.order_id = o.id
                WHERE o.user_id = #{userId}
                  AND o.venue_id = #{venueId}
                  AND i.booking_date = #{bookingDate}
                  AND i.item_status = 'LOCKED'
                  AND o.status IN ('PENDING_PAYMENT', 'MATCHING_PAID', 'BOOKED')
                UNION
                SELECT i.slot_id
                FROM booking_order_item i
                INNER JOIN match_play_room r ON i.order_id = r.host_order_id
                INNER JOIN match_play_participant p ON p.room_id = r.id
                WHERE p.user_id = #{userId}
                  AND p.status = 'JOINED'
                  AND r.venue_id = #{venueId}
                  AND r.booking_date = #{bookingDate}
                  AND r.status IN ('MATCHING', 'FORMED')
                  AND i.item_status = 'LOCKED'
            ) t
            """)
    List<Long> findActiveSlotIdsByUserAndVenueDate(@Param("userId") Long userId,
                                                   @Param("venueId") Long venueId,
                                                   @Param("bookingDate") LocalDate bookingDate);
}
