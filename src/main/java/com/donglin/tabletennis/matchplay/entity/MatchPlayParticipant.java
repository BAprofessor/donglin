package com.donglin.tabletennis.matchplay.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 约球参与者明细实体。
 *
 * @author donglin
 */
@Data
@TableName("match_play_participant")
public class MatchPlayParticipant {

    public static final String ROLE_HOST = "HOST";
    public static final String ROLE_JOINER = "JOINER";

    public static final String STATUS_JOINED = "JOINED";
    public static final String STATUS_REFUNDED = "REFUNDED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long roomId;
    private Long userId;
    private String role;
    private BigDecimal depositAmount;
    private String status;
    private LocalDateTime createTime;
}
