package com.donglin.tabletennis.mq.consumer;

import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.message.SlotReleasedMessage;
import com.donglin.tabletennis.waitlist.WaitlistService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.ConsumeMode;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 球台释放顺序消息消费者：按 slotId 分区单线程顺序执行 ZSet 弹出转正或归还公海池。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = MqConstants.DONGLIN_WAITLIST_TOPIC,
        selectorExpression = MqConstants.TAG_SLOT_RELEASED,
        consumerGroup = MqConstants.GROUP_WAITLIST,
        consumeMode = ConsumeMode.ORDERLY
)
public class WaitlistConsumer implements RocketMQListener<String> {

    private final ObjectMapper objectMapper;
    private final WaitlistService waitlistService;

    @Override
    public void onMessage(String payload) {
        try {
            SlotReleasedMessage msg = objectMapper.readValue(payload, SlotReleasedMessage.class);
            waitlistService.handleSlotReleased(msg);
        } catch (Exception ex) {
            log.error("Failed to process SlotReleasedMessage: {}", payload, ex);
            throw new IllegalStateException(ex);
        }
    }
}
