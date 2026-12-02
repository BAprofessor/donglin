package com.donglin.tabletennis.booking.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 预订主订单 Mapper。
 *
 * @author donglin
 */
public interface BookingOrderMapper extends BaseMapper<BookingOrder> {

    @Update("""
            UPDATE booking_order
            SET status = #{toStatus},
                version = version + 1
            WHERE id = #{id}
              AND status = #{fromStatus}
              AND version = #{expectedVersion}
            """)
    int updateStatusWithVersion(@Param("id") Long id,
                                @Param("fromStatus") String fromStatus,
                                @Param("toStatus") String toStatus,
                                @Param("expectedVersion") Integer expectedVersion);

    @Update("""
            UPDATE booking_order
            SET status = #{toStatus},
                version = version + 1
            WHERE id = #{id}
              AND status = #{fromStatus}
            """)
    int updateStatus(@Param("id") Long id,
                     @Param("fromStatus") String fromStatus,
                     @Param("toStatus") String toStatus);
}
