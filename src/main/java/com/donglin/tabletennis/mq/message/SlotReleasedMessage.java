package com.donglin.tabletennis.mq.message;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 球台时间槽释放顺序消息（按 slotId 分区有序消费）。
 *
 * @author donglin
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlotReleasedMessage {

    private String releaseEventId;
    private Long venueId;
    private Long slotId;
    private Long sourceOrderId;
    private String reason;
}
