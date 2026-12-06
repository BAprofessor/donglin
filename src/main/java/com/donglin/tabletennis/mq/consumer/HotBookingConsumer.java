package com.donglin.tabletennis.mq.consumer;

import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.booking.BookingProgressConstants;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.message.HotBookingMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 黄金时段异步落单消费者。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(
        topic = MqConstants.DONGLIN_BOOKING_TOPIC,
        selectorExpression = MqConstants.TAG_HOT_CREATE,
        consumerGroup = MqConstants.GROUP_BOOKING
)
public class HotBookingConsumer implements RocketMQListener<String> {

    private final ObjectMapper objectMapper;
    private final BookingCoreService bookingCoreService;
    private final StockLuaService stockLuaService;

    @Override
    public void onMessage(String payload) {
        HotBookingMessage msg;
        try {
            msg = objectMapper.readValue(payload, HotBookingMessage.class);
        } catch (Exception ex) {
            log.error("Invalid HotBookingMessage payload: {}", payload, ex);
            return;
        }

        try {
            bookingCoreService.consumeHotBookingInTx(msg);
        } catch (BusinessException ex) {
            log.warn("Hot booking business rejection, compensating Redis stock: requestId={}, reason={}",
                    msg.getRequestId(), ex.getMessage());
            stockLuaService.compensate(
                    msg.getVenueId(),
                    msg.getUserId(),
                    msg.getRequestId(),
                    msg.getSortedSlotIds(),
                    msg.getRobotSlotIds(),
                    BookingProgressConstants.STATUS_FAILED,
                    ex.getMessage());
        }
    }
}
