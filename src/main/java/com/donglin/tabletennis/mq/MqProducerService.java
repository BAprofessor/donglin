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
 * RocketMQ 5 统一生产者封装（支持普通削峰、任意时间定时消息、按 slotId 顺序消息以及事务提交后异步触发）。
 *
 * @author donglin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MqProducerService {

    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper;

    public SendResult sendHotBooking(HotBookingMessage msg) {
        Message<String> message = buildJsonMessage(msg, msg.getRequestId());
        SendResult result = rocketMQTemplate.syncSend(MqConstants.DEST_HOT_CREATE, message);
        log.info("Sent HOT_CREATE message: requestId={}, msgId={}", msg.getRequestId(), result.getMsgId());
        return result;
    }

    public SendResult sendOrderTimeoutDelay(OrderTimeoutMessage msg, long deliverTimeMillis) {
        String key = msg.getOrderId() + "_" + msg.getVersion();
        Message<String> message = buildJsonMessage(msg, key);
        SendResult result = rocketMQTemplate.syncSendDeliverTimeMills(
                MqConstants.DEST_ORDER_TIMEOUT, message, deliverTimeMillis);
        log.info("Sent ORDER_TIMEOUT delay message: key={}, deliverAt={}, msgId={}",
                key, deliverTimeMillis, result.getMsgId());
        return result;
    }

    public SendResult sendMatchAbortDelay(MatchAbortMessage msg, long deliverTimeMillis) {
        String key = msg.getRoomId() + "_" + msg.getVersion();
        Message<String> message = buildJsonMessage(msg, key);
        SendResult result = rocketMQTemplate.syncSendDeliverTimeMills(
                MqConstants.DEST_MATCH_ABORT, message, deliverTimeMillis);
        log.info("Sent MATCH_ABORT delay message: key={}, deliverAt={}, msgId={}",
                key, deliverTimeMillis, result.getMsgId());
        return result;
    }

    public SendResult sendSlotReleasedOrderly(SlotReleasedMessage msg) {
        Message<String> message = buildJsonMessage(msg, msg.getReleaseEventId());
        SendResult result = rocketMQTemplate.syncSendOrderly(
                MqConstants.DEST_SLOT_RELEASED, message, String.valueOf(msg.getSlotId()));
        log.info("Sent SLOT_RELEASED orderly message: slotId={}, eventId={}, msgId={}",
                msg.getSlotId(), msg.getReleaseEventId(), result.getMsgId());
        return result;
    }

    /**
     * 在当前事务提交成功后执行回调（防止 DB 未提交而 MQ/Redis 已经收到事件）。
 *
 * @author donglin
     */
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

    private Message<String> buildJsonMessage(Object payload, String businessKey) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            return MessageBuilder.withPayload(json)
                    .setHeader(RocketMQHeaders.KEYS, businessKey)
                    .build();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize MQ message for key=" + businessKey, ex);
        }
    }
}
