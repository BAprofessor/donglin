package com.donglin.tabletennis.waitlist.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 热门球台候补排队单 Mapper。
 *
 * @author donglin
 */
public interface WaitlistOrderMapper extends BaseMapper<WaitlistOrder> {

    @Update("""
            UPDATE waitlist_order
            SET status = 'FULFILLED',
                active_key = NULL,
                fulfilled_order_id = #{fulfilledOrderId}
            WHERE id = #{id}
              AND status = 'WAITING'
              AND expire_time > NOW()
            """)
    int markFulfilled(@Param("id") Long id, @Param("fulfilledOrderId") Long fulfilledOrderId);

    @Update("""
            UPDATE waitlist_order
            SET status = 'CANCELLED',
                active_key = NULL
            WHERE id = #{id}
              AND user_id = #{userId}
              AND status = 'WAITING'
            """)
    int markCancelled(@Param("id") Long id, @Param("userId") Long userId);

    @Update("""
            UPDATE waitlist_order
            SET status = 'EXPIRED',
                active_key = NULL
            WHERE id = #{id}
              AND status = 'WAITING'
              AND expire_time <= NOW()
            """)
    int markExpiredIfPast(@Param("id") Long id);
}
