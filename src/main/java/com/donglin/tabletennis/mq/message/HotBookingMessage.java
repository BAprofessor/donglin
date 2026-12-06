package com.donglin.tabletennis.mq.message;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 黄金时段异步削峰落单消息。
 *
 * @author donglin
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class HotBookingMessage {

    private String requestId;
    private Long userId;
    private Long venueId;
    private List<Long> sortedSlotIds;
    private List<Long> robotSlotIds;

    public HotBookingMessage(String requestId, Long userId, Long venueId, List<Long> sortedSlotIds) {
        this(requestId, userId, venueId, sortedSlotIds, List.of());
    }
}
