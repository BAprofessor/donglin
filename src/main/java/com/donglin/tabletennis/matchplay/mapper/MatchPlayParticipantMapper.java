package com.donglin.tabletennis.matchplay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.matchplay.entity.MatchPlayParticipant;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 约球参与者明细 Mapper。
 *
 * @author donglin
 */
public interface MatchPlayParticipantMapper extends BaseMapper<MatchPlayParticipant> {

    @Update("UPDATE match_play_participant SET status = 'REFUNDED' WHERE room_id = #{roomId} AND status = 'JOINED'")
    int markAllRefunded(@Param("roomId") Long roomId);
}
