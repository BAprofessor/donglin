package com.donglin.tabletennis.matchplay.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 乒乓球积分约球拼台室实体。
 *
 * @author donglin
 */
@Data
@TableName("match_play_room")
public class MatchPlayRoom {

    public static final String STATUS_MATCHING = "MATCHING";
    public static final String STATUS_FORMED = "FORMED";
    public static final String STATUS_UNFILLED_CANCELLED = "UNFILLED_CANCELLED";
    public static final String STATUS_USER_CANCELLED = "USER_CANCELLED";

    @TableId
    private Long id;
    private Long hostOrderId;
    private Long venueId;
    private Long tableId;
    private LocalDate bookingDate;
    private LocalDateTime startTime;
    private Integer minEloScore;
    private Integer maxEloScore;
    private Integer targetPlayers;
    private Integer currentPlayers;
    private String status;
    private Integer abortMsgSent;
    private Integer version;
    private LocalDateTime createTime;
}
