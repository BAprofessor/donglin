package com.donglin.tabletennis.mq;

import com.donglin.tabletennis.mq.message.HotBookingMessage;
import com.donglin.tabletennis.mq.message.MatchAbortMessage;
import com.donglin.tabletennis.mq.message.OrderTimeoutMessage;
import com.donglin.tabletennis.mq.message.SlotReleasedMessage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * RocketMQ 5 统一生产者封装（普通削峰、任意时间定时、按 slotId 顺序及事务提交后触发）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MqProducerService {

    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper;

    public SendResult sendHotBooking(HotBookingMessage msg) {
        SendResult result = rocketMQTemplate.syncSend(
                MqConstants.DEST_HOT_CREATE, buildJsonMessage(msg, msg.getRequestId()));
        log.info("Sent HOT_CREATE message: requestId={}, msgId={}", msg.getRequestId(), result.getMsgId());
        return result;
    }

    public SendResult sendOrderTimeoutDelay(OrderTimeoutMessage msg, long deliverTimeMillis) {
        return sendDelay(MqConstants.DEST_ORDER_TIMEOUT, msg, msg.getOrderId() + "_" + msg.getVersion(), deliverTimeMillis);
    }

    public SendResult sendMatchAbortDelay(MatchAbortMessage msg, long deliverTimeMillis) {
        return sendDelay(MqConstants.DEST_MATCH_ABORT, msg, msg.getRoomId() + "_" + msg.getVersion(), deliverTimeMillis);
    }

    public SendResult sendSlotReleasedOrderly(SlotReleasedMessage msg) {
        SendResult result = rocketMQTemplate.syncSendOrderly(
                MqConstants.DEST_SLOT_RELEASED,
                buildJsonMessage(msg, msg.getReleaseEventId()),
                String.valueOf(msg.getSlotId()));
        log.info("Sent SLOT_RELEASED orderly message: slotId={}, eventId={}, msgId={}",
                msg.getSlotId(), msg.getReleaseEventId(), result.getMsgId());
        return result;
    }

    public void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private SendResult sendDelay(String dest, Object payload, String key, long deliverTimeMillis) {
        SendResult result = rocketMQTemplate.syncSendDeliverTimeMills(dest, buildJsonMessage(payload, key), deliverTimeMillis);
        log.info("Sent delay message: dest={}, key={}, deliverAt={}, msgId={}", dest, key, deliverTimeMillis, result.getMsgId());
        return result;
    }

    private Message<String> buildJsonMessage(Object payload, String businessKey) {
        try {
            return MessageBuilder.withPayload(objectMapper.writeValueAsString(payload))
                    .setHeader(RocketMQHeaders.KEYS, businessKey).build();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize MQ message for key=" + businessKey, ex);
        }
    }
}
