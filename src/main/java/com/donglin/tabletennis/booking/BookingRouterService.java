package com.donglin.tabletennis.booking;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.SlotMetaCacheService;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.mq.message.HotBookingMessage;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 统一预订路由策略服务：对外统一入口，按时段属性自动分流到同步防死锁落单或 Redis Lua + RocketMQ 异步削峰。
 *
 * @author donglin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookingRouterService {

    private final SlotMetaCacheService slotMetaCacheService;
    private final BookingOrderMapper orderMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final StockLuaService stockLuaService;
    private final MqProducerService mqProducerService;
    private final BookingCoreService bookingCoreService;

    public BookingSubmitResult submitBooking(Long userId, String requestId, Long venueId, List<Long> rawSlotIds) {
        List<Long> sortedSlotIds = BookingCoreService.normalizeAndSortSlotIds(rawSlotIds);
        List<SlotMetaCacheService.SlotMeta> slots = slotMetaCacheService.getSlotMetas(sortedSlotIds);
        if (slots.size() != sortedSlotIds.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "部分所选时间槽不存在");
        }

        boolean hotAsync = false;
        LocalDateTime now = LocalDateTime.now();
        List<Long> sortedRobotSlotIds = new ArrayList<>();
        for (SlotMetaCacheService.SlotMeta slot : slots) {
            if (!Objects.equals(slot.venueId(), venueId)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "不允许跨球馆混合下单");
            }
            if (LocalDateTime.of(slot.bookingDate(), slot.startTime()).isBefore(now)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "不允许预订已开始的时段");
            }
            if (PingpongTableSlot.RESOURCE_ROBOT.equals(slot.resourceType())) {
                sortedRobotSlotIds.add(slot.slotId());
            }
            if (PingpongTableSlot.MODE_HOT_ASYNC.equals(slot.bookingMode())) {
                hotAsync = true;
            }
        }

        if (hotAsync) {
            return submitHotAsync(userId, requestId, venueId, sortedSlotIds, sortedRobotSlotIds);
        }

        BookingOrder order = bookingCoreService.createFullRentOrderInTx(requestId, userId, venueId, sortedSlotIds);
        return new BookingSubmitResult(
                PingpongTableSlot.MODE_NORMAL_SYNC,
                order.getStatus(),
                requestId,
                order.getId(),
                order.getOrderNo(),
                "预订成功，请在15分钟内完成支付");
    }

    private BookingSubmitResult submitHotAsync(
            Long userId, String requestId, Long venueId, List<Long> sortedSlotIds, List<Long> sortedRobotSlotIds) {
        long luaRes = stockLuaService.preDeduct(venueId, userId, requestId, sortedSlotIds, sortedRobotSlotIds);
        if (luaRes == 0L) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST);
        }
        if (luaRes < StockLuaService.ROBOT_LIMIT_ERROR_BASE) {
            throw new BusinessException(ErrorCode.ROBOT_LIMIT_EXCEEDED, "同一时段共享发球机每人限租1台，请勿重复预订");
        }
        if (luaRes < 0L) {
            throw new BusinessException(ErrorCode.SLOT_STOCK_INSUFFICIENT,
                    "第 " + (-luaRes) + " 个所选时段库存不足");
        }

        try {
            mqProducerService.sendHotBooking(
                    new HotBookingMessage(requestId, userId, venueId, sortedSlotIds, sortedRobotSlotIds));
        } catch (Exception ex) {
            log.error("Failed to send HOT_CREATE MQ after Lua pre-deduct, compensating Redis: requestId={}",
                    requestId, ex);
            stockLuaService.compensate(
                    venueId, userId, requestId, sortedSlotIds, sortedRobotSlotIds,
                    BookingProgressConstants.STATUS_FAILED, "排队人数过多，请稍后重试");
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "排队人数过多，请稍后重试");
        }

        return new BookingSubmitResult(
                PingpongTableSlot.MODE_HOT_ASYNC,
                BookingProgressConstants.STATUS_PROCESSING,
                requestId,
                null,
                null,
                "抢号请求已受理，正在排队落单，请轮询订单状态");
    }

    public BookingStatusResult queryBookingStatus(Long venueId, String requestId, Long currentUserId) {
        BookingOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<BookingOrder>().eq(BookingOrder::getRequestId, requestId));
        if (order != null) {
            if (!Objects.equals(order.getUserId(), currentUserId)) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
            }
            return new BookingStatusResult(requestId, order.getStatus(), order.getId(), order.getOrderNo(), null);
        }
        if (venueId != null) {
            Map<Object, Object> progress = stockLuaService.getRequestProgress(venueId, requestId);
            if (!progress.isEmpty()) {
                Object status = progress.get(BookingProgressConstants.FIELD_STATUS);
                Object orderIdObj = progress.get(BookingProgressConstants.FIELD_ORDER_ID);
                Object reasonObj = progress.get(BookingProgressConstants.FIELD_REASON);
                Long orderId = orderIdObj == null ? null : Long.parseLong(String.valueOf(orderIdObj));
                String reason = reasonObj == null ? null : String.valueOf(reasonObj);
                return new BookingStatusResult(requestId, String.valueOf(status), orderId, null, reason);
            }
        }
        return new BookingStatusResult(requestId, BookingProgressConstants.STATUS_NOT_FOUND, null, null, null);
    }

    public BookingDetailVO getOrderDetail(Long orderId, Long userId) {
        BookingOrder order = orderMapper.selectById(orderId);
        if (order == null || !Objects.equals(order.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        List<BookingOrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<BookingOrderItem>()
                        .eq(BookingOrderItem::getOrderId, orderId)
                        .orderByAsc(BookingOrderItem::getSlotId));
        return new BookingDetailVO(order, items);
    }

    public List<BookingOrder> listMyOrders(Long userId) {
        return orderMapper.selectList(
                new LambdaQueryWrapper<BookingOrder>()
                        .eq(BookingOrder::getUserId, userId)
                        .orderByDesc(BookingOrder::getCreateTime));
    }

    public record BookingSubmitResult(
            String bookingMode, String status, String requestId, Long orderId, String orderNo, String tip) {
    }

    public record BookingStatusResult(String requestId, String status, Long orderId, String orderNo, String reason) {
    }

    public record BookingDetailVO(BookingOrder order, List<BookingOrderItem> items) {
    }
}
