package com.donglin.tabletennis.matchplay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 积分约球拼台室 Mapper。
 *
 * @author donglin
 */
public interface MatchPlayRoomMapper extends BaseMapper<MatchPlayRoom> {

    @Update("""
            UPDATE match_play_room
            SET status = CASE WHEN current_players + 1 = target_players THEN 'FORMED' ELSE 'MATCHING' END,
                current_players = current_players + 1,
                version = version + 1
            WHERE id = #{roomId}
              AND status = 'MATCHING'
              AND current_players < target_players
            """)
    int incrementPlayerConditionally(@Param("roomId") Long roomId);

    @Update("""
            UPDATE match_play_room
            SET status = 'UNFILLED_CANCELLED',
                version = version + 1
            WHERE id = #{roomId}
              AND status = 'MATCHING'
            """)
    int markUnfilledCancelled(@Param("roomId") Long roomId);

    @Update("""
            UPDATE match_play_room
            SET abort_msg_sent = 1
            WHERE id = #{roomId}
              AND abort_msg_sent = 0
            """)
    int markAbortMsgSent(@Param("roomId") Long roomId);

    @Update("""
            UPDATE match_play_room
            SET abort_msg_sent = 0
            WHERE id = #{roomId}
              AND status = 'MATCHING'
            """)
    int resetAbortMsgSent(@Param("roomId") Long roomId);

    @Update("""
            UPDATE match_play_room
            SET status = 'USER_CANCELLED',
                version = version + 1
            WHERE host_order_id = #{hostOrderId}
              AND status IN ('MATCHING', 'FORMED')
            """)
    int markUserCancelledByHostOrderId(@Param("hostOrderId") Long hostOrderId);
}
