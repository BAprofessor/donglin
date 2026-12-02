package com.donglin.tabletennis.mq.consumer;

import com.donglin.tabletennis.matchplay.MatchPlayService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.message.MatchAbortMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 积分约球局开赛前2小时自动流局延迟消费者。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = MqConstants.DONGLIN_DELAY_TOPIC,
        selectorExpression = MqConstants.TAG_MATCH_ABORT,
        consumerGroup = MqConstants.GROUP_MATCH_ABORT
)
public class MatchAbortConsumer implements RocketMQListener<String> {

    private final ObjectMapper objectMapper;
    private final MatchPlayService matchPlayService;

    @Override
    public void onMessage(String payload) {
        try {
            MatchAbortMessage msg = objectMapper.readValue(payload, MatchAbortMessage.class);
            matchPlayService.abortUnfilledRoom(msg.getRoomId(), msg.getVersion());
        } catch (Exception ex) {
            log.error("Failed to process MatchAbortMessage: {}", payload, ex);
            throw new IllegalStateException(ex);
        }
    }
}
