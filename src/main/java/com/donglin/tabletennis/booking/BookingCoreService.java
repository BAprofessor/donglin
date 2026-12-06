package com.donglin.tabletennis.booking;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayParticipantMapper;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayRoomMapper;
import com.donglin.tabletennis.mq.MqConsumeService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.mq.SlotReleaseReason;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.mq.message.HotBookingMessage;
import com.donglin.tabletennis.mq.message.OrderTimeoutMessage;
import com.donglin.tabletennis.mq.message.SlotReleasedMessage;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 预订核心事务服务：承担同步/异步落单（升序防死锁批量扣减）、支付、退订、超时关单及候补转正成单。
 *
 * @author donglin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookingCoreService {

    private static final long PAYMENT_TIMEOUT_MINUTES = 15L;
    private static final int MAX_SLOTS_PER_ORDER = 28;

    private final PingpongTableSlotMapper slotMapper;
    private final BookingOrderMapper orderMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final SysUserMapper sysUserMapper;
    private final MatchPlayRoomMapper matchPlayRoomMapper;
    private final MatchPlayParticipantMapper matchPlayParticipantMapper;
    private final SnowflakeIdGenerator idGenerator;
    private final SlotBitmapService slotBitmapService;
    private final StockLuaService stockLuaService;
    private final MqConsumeService mqConsumeService;
    private final MqProducerService mqProducerService;

    /**
     * 同步整租连场落单：严格按 slotId 升序批量条件更新，消除并发死锁并校验 affectedRows == size。
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingOrder createFullRentOrderInTx(String requestId, Long userId, Long venueId, List<Long> rawSlotIds) {
        List<Long> sortedSlotIds = normalizeAndSortSlotIds(rawSlotIds);
        return doCreateFullRentOrder(requestId, userId, venueId, sortedSlotIds, true);
    }

    /**
     * 黄金放号异步消费落单：本地幂等表抢占 + 升序防死锁扣减 MySQL 库存 + 清理预扣流水。
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingOrder consumeHotBookingInTx(HotBookingMessage msg) {
        boolean claimed = mqConsumeService.tryClaim(
                MqConstants.GROUP_BOOKING,
                msg.getRequestId(),
                MqConstants.DONGLIN_BOOKING_TOPIC,
                MqConsumeRecord.STATUS_SUCCESS);
        if (!claimed) {
            log.info("Skip hot booking message already consumed or aborted by reconcile: requestId={}",
                    msg.getRequestId());
            return null;
        }

        List<Long> sortedSlotIds = normalizeAndSortSlotIds(msg.getSortedSlotIds());
        BookingOrder order = doCreateFullRentOrder(msg.getRequestId(), msg.getUserId(), msg.getVenueId(), sortedSlotIds, false);
        mqProducerService.runAfterCommit(() ->
                stockLuaService.markRequestSuccess(msg.getVenueId(), msg.getRequestId(), order.getId()));
        return order;
    }

    /**
     * 支付订单（扣减用户模拟余额，PENDING_PAYMENT -> BOOKED）。
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingOrder payOrder(Long orderId, Long userId) {
        BookingOrder order = orderMapper.selectById(orderId);
        if (order == null || !Objects.equals(order.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        if (!BookingOrder.STATUS_PENDING_PAYMENT.equals(order.getStatus())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "当前订单状态不可支付: " + order.getStatus());
        }
        if (order.getExpireTime().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "订单已超过支付截止时间");
        }

        int balanceRows = sysUserMapper.deductBalance(userId, order.getTotalAmount());
        if (balanceRows == 0) {
            throw new BusinessException(ErrorCode.BALANCE_INSUFFICIENT);
        }

        int updated = orderMapper.updateStatusWithVersion(
                orderId, BookingOrder.STATUS_PENDING_PAYMENT, BookingOrder.STATUS_BOOKED, order.getVersion());
        if (updated == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_CONFLICT, "订单状态已变更，请刷新后重试");
        }
        return orderMapper.selectById(orderId);
    }

    /**
     * 用户主动退订：退还发起人全额（若已支付）并释放约球室与订单，发送 SLOT_RELEASED 顺序消息给候补队列。
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingOrder cancelOrder(Long orderId, Long userId) {
        BookingOrder order = orderMapper.selectById(orderId);
        if (order == null || !Objects.equals(order.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        String fromStatus = order.getStatus();
        if (!BookingOrder.STATUS_PENDING_PAYMENT.equals(fromStatus)
                && !BookingOrder.STATUS_MATCHING_PAID.equals(fromStatus)
                && !BookingOrder.STATUS_BOOKED.equals(fromStatus)) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "当前订单状态不允许取消: " + fromStatus);
        }

        List<BookingOrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<BookingOrderItem>()
                        .eq(BookingOrderItem::getOrderId, orderId)
                        .eq(BookingOrderItem::getItemStatus, BookingOrderItem.ITEM_LOCKED)
                        .orderByAsc(BookingOrderItem::getSlotId));
        if (!items.isEmpty()) {
            List<Long> slotIds = items.stream().map(BookingOrderItem::getSlotId).distinct().sorted().toList();
            List<PingpongTableSlot> slots = slotMapper.selectOrderedByIds(slotIds);
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime earliestStart = slots.stream()
                    .map(s -> LocalDateTime.of(s.getBookingDate(), s.getStartTime()))
                    .min(LocalDateTime::compareTo)
                    .orElse(null);
            if (earliestStart != null && !earliestStart.isAfter(now)) {
                throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "场次已开始或已结束，无法退订");
            }
        }

        int updated = orderMapper.updateStatusWithVersion(
                orderId, fromStatus, BookingOrder.STATUS_USER_CANCELLED, order.getVersion());
        if (updated == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_CONFLICT, "订单状态发生并发变更");
        }

        if (BookingOrder.STATUS_BOOKED.equals(fromStatus)
                || BookingOrder.STATUS_MATCHING_PAID.equals(fromStatus)) {
            sysUserMapper.refundBalance(userId, order.getTotalAmount());
        }

        if (BookingOrder.TYPE_MATCH_PLAY.equals(order.getOrderType())) {
            matchPlayRoomMapper.markUserCancelledByHostOrderId(orderId);
            MatchPlayRoom room = matchPlayRoomMapper.selectOne(
                    new LambdaQueryWrapper<MatchPlayRoom>().eq(MatchPlayRoom::getHostOrderId, orderId));
            if (room != null) {
                matchPlayParticipantMapper.markAllRefunded(room.getId());
            }
        }

        releaseItemsAndPublishEvents(order, items, SlotReleaseReason.USER_CANCELLED);
        return orderMapper.selectById(orderId);
    }

    /**
     * 管理员代客强制退订：支持取消任意未完成订单、全额退款（若已支付）并释放约球室与时段。
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingOrder cancelOrderByAdmin(Long orderId) {
        BookingOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        String fromStatus = order.getStatus();
        if (!BookingOrder.STATUS_PENDING_PAYMENT.equals(fromStatus)
                && !BookingOrder.STATUS_MATCHING_PAID.equals(fromStatus)
                && !BookingOrder.STATUS_BOOKED.equals(fromStatus)) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "当前订单状态不允许取消: " + fromStatus);
        }

        int updated = orderMapper.updateStatusWithVersion(
                orderId, fromStatus, BookingOrder.STATUS_USER_CANCELLED, order.getVersion());
        if (updated == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_CONFLICT, "订单状态发生并发变更");
        }

        if (BookingOrder.STATUS_BOOKED.equals(fromStatus)
                || BookingOrder.STATUS_MATCHING_PAID.equals(fromStatus)) {
            sysUserMapper.refundBalance(order.getUserId(), order.getTotalAmount());
        }

        if (BookingOrder.TYPE_MATCH_PLAY.equals(order.getOrderType())) {
            matchPlayRoomMapper.markUserCancelledByHostOrderId(orderId);
            MatchPlayRoom room = matchPlayRoomMapper.selectOne(
                    new LambdaQueryWrapper<MatchPlayRoom>().eq(MatchPlayRoom::getHostOrderId, orderId));
            if (room != null) {
                matchPlayParticipantMapper.markAllRefunded(room.getId());
            }
        }

        List<BookingOrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<BookingOrderItem>()
                        .eq(BookingOrderItem::getOrderId, orderId)
                        .eq(BookingOrderItem::getItemStatus, BookingOrderItem.ITEM_LOCKED)
                        .orderByAsc(BookingOrderItem::getSlotId));
        releaseItemsAndPublishEvents(order, items, SlotReleaseReason.USER_CANCELLED);
        return orderMapper.selectById(orderId);
    }

    /**
     * 15 分钟延迟关单：PENDING_PAYMENT -> TIMEOUT_CLOSED，并触发 SLOT_RELEASED 顺序消息。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean closeTimeoutOrder(Long orderId, Integer version) {
        String bizKey = orderId + "_" + version;
        boolean claimed = mqConsumeService.tryClaim(
                MqConstants.GROUP_ORDER_TIMEOUT,
                bizKey,
                MqConstants.DONGLIN_DELAY_TOPIC,
                MqConsumeRecord.STATUS_SUCCESS);
        if (!claimed) {
            return false;
        }

        BookingOrder order = orderMapper.selectById(orderId);
        if (order == null || !BookingOrder.STATUS_PENDING_PAYMENT.equals(order.getStatus())) {
            return false;
        }
        int updated = orderMapper.updateStatusWithVersion(
                orderId, BookingOrder.STATUS_PENDING_PAYMENT, BookingOrder.STATUS_TIMEOUT_CLOSED, order.getVersion());
        if (updated == 0) {
            return false;
        }

        releaseItemsAndPublishEvents(order, SlotReleaseReason.TIMEOUT_CLOSED);
        log.info("Timeout closed booking order: orderId={}, orderNo={}", order.getId(), order.getOrderNo());
        return true;
    }

    /**
     * 候补转正过户成单（槽位保持锁定状态直接过户给候补用户，无公海抢票空窗）。
     */
    @Transactional(rollbackFor = Exception.class)
    public BookingOrder createWaitlistFulfilledOrderInTx(
            Long waitlistId, Long userId, PingpongTableSlot slot, BigDecimal amount) {
        BookingOrder order = new BookingOrder();
        long orderId = idGenerator.nextId();
        order.setId(orderId);
        order.setOrderNo("DLW" + orderId);
        order.setRequestId("WL_" + waitlistId);
        order.setUserId(userId);
        order.setVenueId(slot.getVenueId());
        order.setOrderType(BookingOrder.TYPE_WAITLIST_TURN);
        order.setSlotCount(1);
        order.setTotalAmount(amount);
        order.setStatus(BookingOrder.STATUS_BOOKED);
        order.setExpireTime(LocalDateTime.of(slot.getBookingDate(), slot.getStartTime()));
        order.setVersion(0);
        orderMapper.insert(order);

        BookingOrderItem item = new BookingOrderItem();
        item.setOrderId(orderId);
        item.setUserId(userId);
        item.setSlotId(slot.getId());
        item.setTableId(slot.getTableId());
        item.setBookingDate(slot.getBookingDate());
        item.setSlotIndex(slot.getSlotIndex());
        item.setPrice(amount);
        item.setItemStatus(BookingOrderItem.ITEM_LOCKED);
        item.setRobotLimitSlotId(null);
        orderItemMapper.insert(item);
        return order;
    }

    private BookingOrder doCreateFullRentOrder(
            String requestId, Long userId, Long venueId, List<Long> sortedSlotIds, boolean syncPath) {
        List<PingpongTableSlot> slots = slotMapper.selectOrderedByIds(sortedSlotIds);
        if (slots.size() != sortedSlotIds.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "部分所选时间槽不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        for (PingpongTableSlot slot : slots) {
            if (!Objects.equals(slot.getVenueId(), venueId)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "不允许跨球馆混合下单");
            }
            if (syncPath && LocalDateTime.of(slot.getBookingDate(), slot.getStartTime()).isBefore(now)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "不允许预订已开始的时段");
            }
        }

        // 升序批量条件更新：affectedRows 必须严格等于 slotIds.size()，否则整个事务回滚
        int affectedRows = slotMapper.batchDeductStock(sortedSlotIds);
        if (affectedRows != sortedSlotIds.size()) {
            throw new BusinessException(ErrorCode.SLOT_STOCK_INSUFFICIENT);
        }

        BigDecimal totalAmount = slots.stream()
                .map(PingpongTableSlot::getPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        long orderId = idGenerator.nextId();
        LocalDateTime expireTime = LocalDateTime.now().plusMinutes(PAYMENT_TIMEOUT_MINUTES);

        BookingOrder order = new BookingOrder();
        order.setId(orderId);
        order.setOrderNo("DL" + orderId);
        order.setRequestId(requestId);
        order.setUserId(userId);
        order.setVenueId(venueId);
        order.setOrderType(BookingOrder.TYPE_FULL_RENT);
        order.setSlotCount(slots.size());
        order.setTotalAmount(totalAmount);
        order.setStatus(BookingOrder.STATUS_PENDING_PAYMENT);
        order.setExpireTime(expireTime);
        order.setVersion(0);

        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST, "该请求已生成订单，请勿重复提交");
        }

        List<Long> robotSlotIds = new java.util.ArrayList<>();
        for (PingpongTableSlot slot : slots) {
            boolean isRobot = PingpongTableSlot.RESOURCE_ROBOT.equals(slot.getResourceType());
            BookingOrderItem item = new BookingOrderItem();
            item.setOrderId(orderId);
            item.setUserId(userId);
            item.setSlotId(slot.getId());
            item.setTableId(slot.getTableId());
            item.setBookingDate(slot.getBookingDate());
            item.setSlotIndex(slot.getSlotIndex());
            item.setPrice(slot.getPrice());
            item.setItemStatus(BookingOrderItem.ITEM_LOCKED);
            item.setRobotLimitSlotId(isRobot ? slot.getId() : null);
            try {
                orderItemMapper.insert(item);
            } catch (DuplicateKeyException ex) {
                throw new BusinessException(ErrorCode.ROBOT_LIMIT_EXCEEDED);
            }
            if (isRobot) {
                robotSlotIds.add(slot.getId());
            }
        }

        long deliverAt = System.currentTimeMillis() + Duration.ofMinutes(PAYMENT_TIMEOUT_MINUTES).toMillis();
        mqProducerService.runAfterCommit(() -> {
            if (syncPath) {
                stockLuaService.decrStocksIfPresent(venueId, sortedSlotIds);
                if (!robotSlotIds.isEmpty()) {
                    stockLuaService.markRobotLimitOwned(venueId, userId, requestId, robotSlotIds);
                }
            }
            slotBitmapService.setSlotsOccupied(slots, true);
            try {
                mqProducerService.sendOrderTimeoutDelay(new OrderTimeoutMessage(orderId, 0), deliverAt);
            } catch (Exception ex) {
                log.error("Failed to send ORDER_TIMEOUT delay message for orderId={}", orderId, ex);
            }
        });
        return order;
    }

    private void releaseItemsAndPublishEvents(BookingOrder order, String reason) {
        List<BookingOrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<BookingOrderItem>()
                        .eq(BookingOrderItem::getOrderId, order.getId())
                        .eq(BookingOrderItem::getItemStatus, BookingOrderItem.ITEM_LOCKED)
                        .orderByAsc(BookingOrderItem::getSlotId));
        releaseItemsAndPublishEvents(order, items, reason);
    }

    private void releaseItemsAndPublishEvents(
            BookingOrder order, List<BookingOrderItem> items, String reason) {
        List<Long> robotSlotIds = items.stream()
                .map(BookingOrderItem::getRobotLimitSlotId)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        orderItemMapper.releaseItemsByOrderId(order.getId());

        mqProducerService.runAfterCommit(() -> {
            if (!robotSlotIds.isEmpty()) {
                stockLuaService.releaseRobotLimitIfOwned(
                        order.getVenueId(), order.getUserId(), order.getRequestId(), robotSlotIds);
            }
            for (BookingOrderItem item : items) {
                String eventId = order.getOrderNo() + "_" + item.getSlotId() + "_" + reason;
                mqProducerService.sendSlotReleasedOrderly(new SlotReleasedMessage(
                        eventId, order.getVenueId(), item.getSlotId(), order.getId(), reason));
            }
        });
    }

    public static List<Long> normalizeAndSortSlotIds(List<Long> rawSlotIds) {
        if (rawSlotIds == null || rawSlotIds.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "至少选择一个时间槽");
        }
        if (rawSlotIds.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "时间槽ID不能为空");
        }
        List<Long> sorted = rawSlotIds.stream().distinct().sorted().toList();
        if (sorted.size() > MAX_SLOTS_PER_ORDER) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "单次最多选择 " + MAX_SLOTS_PER_ORDER + " 个时间槽");
        }
        return sorted;
    }
}
