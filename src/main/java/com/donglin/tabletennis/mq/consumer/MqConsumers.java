package com.donglin.tabletennis.mq.consumer;

import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.booking.BookingProgressConstants;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.matchplay.MatchPlayService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.message.HotBookingMessage;
import com.donglin.tabletennis.mq.message.MatchAbortMessage;
import com.donglin.tabletennis.mq.message.OrderTimeoutMessage;
import com.donglin.tabletennis.mq.message.SlotReleasedMessage;
import com.donglin.tabletennis.waitlist.WaitlistService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.ConsumeMode;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * RocketMQ 5 业务消费者集合（热门异步落单、订单超时关单、约球流局、候补顺序递补）。
 */
@Slf4j
public final class MqConsumers {

    private MqConsumers() {}

    private static <T> void consumeJson(ObjectMapper om, String payload, Class<T> type, Consumer<T> handler) {
        try {
            handler.accept(om.readValue(payload, type));
        } catch (Exception ex) {
            log.error("Failed to process {}: {}", type.getSimpleName(), payload, ex);
            throw new IllegalStateException(ex);
        }
    }

    @Component
    @RequiredArgsConstructor
    @RocketMQMessageListener(
            topic = MqConstants.DONGLIN_BOOKING_TOPIC,
            selectorExpression = MqConstants.TAG_HOT_CREATE,
            consumerGroup = MqConstants.GROUP_BOOKING)
    public static class HotBookingConsumer implements RocketMQListener<String> {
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
                        msg.getVenueId(), msg.getUserId(), msg.getRequestId(),
                        msg.getSortedSlotIds(), msg.getRobotSlotIds(),
                        BookingProgressConstants.STATUS_FAILED, ex.getMessage());
            }
        }
    }

    @Component
    @RequiredArgsConstructor
    @RocketMQMessageListener(
            topic = MqConstants.DONGLIN_DELAY_TOPIC,
            selectorExpression = MqConstants.TAG_ORDER_TIMEOUT,
            consumerGroup = MqConstants.GROUP_ORDER_TIMEOUT)
    public static class OrderTimeoutConsumer implements RocketMQListener<String> {
        private final ObjectMapper objectMapper;
        private final BookingCoreService bookingCoreService;

        @Override
        public void onMessage(String payload) {
            consumeJson(objectMapper, payload, OrderTimeoutMessage.class,
                    msg -> bookingCoreService.closeTimeoutOrder(msg.getOrderId(), msg.getVersion()));
        }
    }

    @Component
    @RequiredArgsConstructor
    @RocketMQMessageListener(
            topic = MqConstants.DONGLIN_DELAY_TOPIC,
            selectorExpression = MqConstants.TAG_MATCH_ABORT,
            consumerGroup = MqConstants.GROUP_MATCH_ABORT)
    public static class MatchAbortConsumer implements RocketMQListener<String> {
        private final ObjectMapper objectMapper;
        private final MatchPlayService matchPlayService;

        @Override
        public void onMessage(String payload) {
            consumeJson(objectMapper, payload, MatchAbortMessage.class,
                    msg -> matchPlayService.abortUnfilledRoom(msg.getRoomId(), msg.getVersion()));
        }
    }

    @Component
    @RequiredArgsConstructor
    @RocketMQMessageListener(
            topic = MqConstants.DONGLIN_WAITLIST_TOPIC,
            selectorExpression = MqConstants.TAG_SLOT_RELEASED,
            consumerGroup = MqConstants.GROUP_WAITLIST,
            consumeMode = ConsumeMode.ORDERLY)
    public static class WaitlistConsumer implements RocketMQListener<String> {
        private final ObjectMapper objectMapper;
        private final WaitlistService waitlistService;

        @Override
        public void onMessage(String payload) {
            consumeJson(objectMapper, payload, SlotReleasedMessage.class, waitlistService::handleSlotReleased);
        }
    }
}
