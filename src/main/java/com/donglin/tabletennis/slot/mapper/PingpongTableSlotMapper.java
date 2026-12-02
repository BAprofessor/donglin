package com.donglin.tabletennis.slot.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 时间槽位与库存 Mapper（包含防死锁升序批量条件扣减与库存回补 SQL）。
 *
 * @author donglin
 */
public interface PingpongTableSlotMapper extends BaseMapper<PingpongTableSlot> {

    @Update("""
            <script>
            UPDATE pingpong_table_slot
            SET status = CASE WHEN available_stock = 1 THEN 'LOCKED' ELSE 'AVAILABLE' END,
                available_stock = available_stock - 1,
                version = version + 1
            WHERE id IN
            <foreach collection="slotIds" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
              AND status = 'AVAILABLE'
              AND available_stock &gt;= 1
            </script>
            """)
    int batchDeductStock(@Param("slotIds") List<Long> slotIds);

    @Update("""
            <script>
            UPDATE pingpong_table_slot
            SET available_stock = LEAST(total_stock, available_stock + 1),
                status = 'AVAILABLE',
                version = version + 1
            WHERE id IN
            <foreach collection="slotIds" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int batchRestoreStock(@Param("slotIds") List<Long> slotIds);

    @Select("""
            <script>
            SELECT id, venue_id, table_id, resource_type, booking_date, slot_index,
                   start_time, end_time, price, booking_mode, total_stock,
                   available_stock, status, version, create_time, update_time
            FROM pingpong_table_slot
            WHERE id IN
            <foreach collection="slotIds" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            ORDER BY id ASC
            </script>
            """)
    List<PingpongTableSlot> selectOrderedByIds(@Param("slotIds") List<Long> slotIds);
}
