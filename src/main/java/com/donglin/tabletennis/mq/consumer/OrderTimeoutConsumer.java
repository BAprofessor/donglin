package com.donglin.tabletennis.mq.consumer;

import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.message.OrderTimeoutMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 15 分钟待支付订单超时关单延迟消费者。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = MqConstants.DONGLIN_DELAY_TOPIC,
        selectorExpression = MqConstants.TAG_ORDER_TIMEOUT,
        consumerGroup = MqConstants.GROUP_ORDER_TIMEOUT
)
public class OrderTimeoutConsumer implements RocketMQListener<String> {

    private final ObjectMapper objectMapper;
    private final BookingCoreService bookingCoreService;

    @Override
    public void onMessage(String payload) {
        try {
            OrderTimeoutMessage msg = objectMapper.readValue(payload, OrderTimeoutMessage.class);
            bookingCoreService.closeTimeoutOrder(msg.getOrderId(), msg.getVersion());
        } catch (Exception ex) {
            log.error("Failed to process OrderTimeoutMessage: {}", payload, ex);
            throw new IllegalStateException(ex);
        }
    }
}
