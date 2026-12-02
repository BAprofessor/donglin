package com.donglin.tabletennis.mq.message;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 积分约球局开赛前未满员自动流局定时消息。
 *
 * @author donglin
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MatchAbortMessage {

    private Long roomId;
    private Integer version;
}
