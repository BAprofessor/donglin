package com.donglin.tabletennis.matchplay;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.matchplay.entity.MatchPlayParticipant;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayParticipantMapper;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayRoomMapper;
import com.donglin.tabletennis.mq.MqConsumeService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.mq.SlotReleaseReason;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.mq.message.MatchAbortMessage;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 积分分级约球与开赛前2小时自动流局服务。
 *
 * @author donglin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MatchPlayService {

    /** RocketMQ Broker 默认定时上限 72h，48h 内直投，超过由定时任务二级补发。 */
    static final long DIRECT_DISPATCH_HOURS = 48L;
    static final long ABORT_BEFORE_START_HOURS = 2L;
    private static final int SINGLES_PLAYERS = 2;
    private static final int DOUBLES_PLAYERS = 4;

    private final PingpongTableSlotMapper slotMapper;
    private final BookingOrderMapper orderMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final MatchPlayRoomMapper roomMapper;
    private final MatchPlayParticipantMapper participantMapper;
    private final SysUserMapper sysUserMapper;
    private final SnowflakeIdGenerator idGenerator;
    private final SlotBitmapService slotBitmapService;
    private final StockLuaService stockLuaService;
    private final MqConsumeService mqConsumeService;
    private final MqProducerService mqProducerService;

    /**
     * 发起积分约球局：锁定球台并由发起人全额预付场费，根据距开赛时间决定直投流局延迟消息或留待二级补发。
     */
    @Transactional(rollbackFor = Exception.class)
    public MatchRoomDetailVO createMatchRoom(
            Long userId, String requestId, Long venueId, List<Long> rawSlotIds,
            int minEloScore, int maxEloScore, int targetPlayers) {
        if (targetPlayers != SINGLES_PLAYERS && targetPlayers != DOUBLES_PLAYERS) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "约球目标人数仅支持单打(2人)或双打(4人)");
        }
        if (minEloScore > maxEloScore) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "积分区间下限不能大于上限");
        }
        SysUser host = sysUserMapper.selectById(userId);
        if (host == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        if (host.getEloScore() < minEloScore || host.getEloScore() > maxEloScore) {
            throw new BusinessException(ErrorCode.ELO_SCORE_NOT_MATCH, "发起人自身积分不在设定区间内");
        }

        List<Long> sortedSlotIds = BookingCoreService.normalizeAndSortSlotIds(rawSlotIds);
        List<PingpongTableSlot> slots = slotMapper.selectOrderedByIds(sortedSlotIds);
        if (slots.size() != sortedSlotIds.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "部分时间槽不存在");
        }
        for (PingpongTableSlot slot : slots) {
            if (!Objects.equals(slot.getVenueId(), venueId)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "不允许跨球馆混合下单");
            }
            if (PingpongTableSlot.RESOURCE_ROBOT.equals(slot.getResourceType())) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "积分约球仅支持选择球台，不能包含共享发球机");
            }
        }
        List<PingpongTableSlot> tableSlots = slots.stream()
                .filter(s -> PingpongTableSlot.RESOURCE_TABLE.equals(s.getResourceType()))
                .toList();
        if (tableSlots.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "约球局必须至少包含一个球台时段");
        }
        Set<Long> distinctTables = tableSlots.stream().map(PingpongTableSlot::getTableId).collect(Collectors.toSet());
        if (distinctTables.size() > 1) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "单次约球只能锁定同一张球台");
        }
        Set<LocalDate> distinctDates = slots.stream().map(PingpongTableSlot::getBookingDate).collect(Collectors.toSet());
        if (distinctDates.size() > 1) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "单次约球只能选择同一天的时段");
        }

        PingpongTableSlot firstTableSlot = tableSlots.stream()
                .min((a, b) -> Integer.compare(a.getSlotIndex(), b.getSlotIndex()))
                .orElseThrow();
        LocalDateTime matchStart = LocalDateTime.of(firstTableSlot.getBookingDate(), firstTableSlot.getStartTime());
        LocalDateTime abortTime = matchStart.minusHours(ABORT_BEFORE_START_HOURS);
        LocalDateTime now = LocalDateTime.now();
        if (!abortTime.isAfter(now)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "距离开球不足2小时，无法发起拼台约球");
        }

        // 升序防死锁批量扣减库存
        int affectedRows = slotMapper.batchDeductStock(sortedSlotIds);
        if (affectedRows != sortedSlotIds.size()) {
            throw new BusinessException(ErrorCode.SLOT_STOCK_INSUFFICIENT);
        }

        BigDecimal totalAmount = slots.stream()
                .map(PingpongTableSlot::getPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sysUserMapper.deductBalance(userId, totalAmount) == 0) {
            throw new BusinessException(ErrorCode.BALANCE_INSUFFICIENT);
        }

        long orderId = idGenerator.nextId();
        BookingOrder order = new BookingOrder();
        order.setId(orderId);
        order.setOrderNo("DLM" + orderId);
        order.setRequestId(requestId);
        order.setUserId(userId);
        order.setVenueId(venueId);
        order.setOrderType(BookingOrder.TYPE_MATCH_PLAY);
        order.setSlotCount(slots.size());
        order.setTotalAmount(totalAmount);
        order.setStatus(BookingOrder.STATUS_MATCHING_PAID);
        order.setExpireTime(abortTime);
        order.setVersion(0);
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST);
        }

        for (PingpongTableSlot slot : slots) {
            BookingOrderItem item = new BookingOrderItem();
            item.setOrderId(orderId);
            item.setUserId(userId);
            item.setSlotId(slot.getId());
            item.setTableId(slot.getTableId());
            item.setBookingDate(slot.getBookingDate());
            item.setSlotIndex(slot.getSlotIndex());
            item.setPrice(slot.getPrice());
            item.setItemStatus(BookingOrderItem.ITEM_LOCKED);
            item.setRobotLimitSlotId(null);
            orderItemMapper.insert(item);
        }

        boolean sendNow = !abortTime.isAfter(now.plusHours(DIRECT_DISPATCH_HOURS));
        long roomId = idGenerator.nextId();
        MatchPlayRoom room = new MatchPlayRoom();
        room.setId(roomId);
        room.setHostOrderId(orderId);
        room.setVenueId(venueId);
        room.setTableId(firstTableSlot.getTableId());
        room.setBookingDate(firstTableSlot.getBookingDate());
        room.setStartTime(matchStart);
        room.setMinEloScore(minEloScore);
        room.setMaxEloScore(maxEloScore);
        room.setTargetPlayers(targetPlayers);
        room.setCurrentPlayers(1);
        room.setStatus(MatchPlayRoom.STATUS_MATCHING);
        room.setAbortMsgSent(sendNow ? 1 : 0);
        room.setVersion(0);
        roomMapper.insert(room);

        MatchPlayParticipant hostParticipant = new MatchPlayParticipant();
        hostParticipant.setRoomId(roomId);
        hostParticipant.setUserId(userId);
        hostParticipant.setRole(MatchPlayParticipant.ROLE_HOST);
        hostParticipant.setDepositAmount(totalAmount);
        hostParticipant.setStatus(MatchPlayParticipant.STATUS_JOINED);
        participantMapper.insert(hostParticipant);

        long deliverAt = abortTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        mqProducerService.runAfterCommit(() -> {
            stockLuaService.decrStocksIfPresent(venueId, sortedSlotIds);
            slotBitmapService.setSlotsOccupied(slots, true);
            if (sendNow) {
                try {
                    mqProducerService.sendMatchAbortDelay(new MatchAbortMessage(roomId, 0), deliverAt);
                } catch (Exception ex) {
                    log.error("Failed to send MATCH_ABORT delay message for roomId={}, resetting abortMsgSent",
                            roomId, ex);
                    roomMapper.resetAbortMsgSent(roomId);
                }
            }
        });
        return new MatchRoomDetailVO(room, List.of(hostParticipant));
    }

    /**
     * 球友加入积分约球局：校验积分区间与截止时间、防重复报名、条件更新人数并在满员时成局。
     */
    @Transactional(rollbackFor = Exception.class)
    public MatchRoomDetailVO joinMatchRoom(Long userId, Long roomId) {
        SysUser joiner = sysUserMapper.selectById(userId);
        if (joiner == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        MatchPlayRoom room = roomMapper.selectById(roomId);
        if (room == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "约球局不存在");
        }
        if (!MatchPlayRoom.STATUS_MATCHING.equals(room.getStatus())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "该约球局已结束或已成局");
        }
        if (room.getStartTime() != null
                && !room.getStartTime().minusHours(ABORT_BEFORE_START_HOURS).isAfter(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "距离开球不足2小时，该约球局已截止加入");
        }
        if (joiner.getEloScore() < room.getMinEloScore() || joiner.getEloScore() > room.getMaxEloScore()) {
            throw new BusinessException(ErrorCode.ELO_SCORE_NOT_MATCH);
        }

        MatchPlayParticipant participant = new MatchPlayParticipant();
        participant.setRoomId(roomId);
        participant.setUserId(userId);
        participant.setRole(MatchPlayParticipant.ROLE_JOINER);
        participant.setDepositAmount(BigDecimal.ZERO);
        participant.setStatus(MatchPlayParticipant.STATUS_JOINED);
        try {
            participantMapper.insert(participant);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST, "您已加入该约球局");
        }

        int updated = roomMapper.incrementPlayerConditionally(roomId);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_CONFLICT, "约球局名额已被抢满或已关闭");
        }

        MatchPlayRoom latestRoom = roomMapper.selectById(roomId);
        if (MatchPlayRoom.STATUS_FORMED.equals(latestRoom.getStatus())) {
            orderMapper.updateStatus(
                    room.getHostOrderId(), BookingOrder.STATUS_MATCHING_PAID, BookingOrder.STATUS_BOOKED);
        }

        List<MatchPlayParticipant> participants = participantMapper.selectList(
                new LambdaQueryWrapper<MatchPlayParticipant>().eq(MatchPlayParticipant::getRoomId, roomId));
        return new MatchRoomDetailVO(latestRoom, participants);
    }

    /**
     * 开赛前 2 小时流局消费者调用：未满员则流局、全额退还发起人预付款并发送 SLOT_RELEASED 事件。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean abortUnfilledRoom(Long roomId, Integer version) {
        String bizKey = roomId + "_" + version;
        boolean claimed = mqConsumeService.tryClaim(
                MqConstants.GROUP_MATCH_ABORT,
                bizKey,
                MqConstants.DONGLIN_DELAY_TOPIC,
                MqConsumeRecord.STATUS_SUCCESS);
        if (!claimed) {
            return false;
        }

        int updated = roomMapper.markUnfilledCancelled(roomId);
        if (updated == 0) {
            // 已成局(FORMED)或已取消，直接忽略
            return false;
        }

        MatchPlayRoom room = roomMapper.selectById(roomId);
        List<MatchPlayParticipant> joinedList = participantMapper.selectList(
                new LambdaQueryWrapper<MatchPlayParticipant>()
                        .eq(MatchPlayParticipant::getRoomId, roomId)
                        .eq(MatchPlayParticipant::getStatus, MatchPlayParticipant.STATUS_JOINED));
        for (MatchPlayParticipant participant : joinedList) {
            if (participant.getDepositAmount() != null
                    && participant.getDepositAmount().compareTo(BigDecimal.ZERO) > 0) {
                sysUserMapper.refundBalance(participant.getUserId(), participant.getDepositAmount());
            }
        }
        participantMapper.markAllRefunded(roomId);

        BookingOrder order = orderMapper.selectById(room.getHostOrderId());
        if (order != null) {
            orderMapper.updateStatus(
                    order.getId(), BookingOrder.STATUS_MATCHING_PAID, BookingOrder.STATUS_UNFILLED_CANCELLED);
            List<BookingOrderItem> items = orderItemMapper.selectList(
                    new LambdaQueryWrapper<BookingOrderItem>()
                            .eq(BookingOrderItem::getOrderId, order.getId())
                            .eq(BookingOrderItem::getItemStatus, BookingOrderItem.ITEM_LOCKED)
                            .orderByAsc(BookingOrderItem::getSlotId));
            orderItemMapper.releaseItemsByOrderId(order.getId());

            mqProducerService.runAfterCommit(() -> {
                for (BookingOrderItem item : items) {
                    String eventId = order.getOrderNo() + "_" + item.getSlotId() + "_" + SlotReleaseReason.MATCH_ABORT;
                    mqProducerService.sendSlotReleasedOrderly(new SlotReleasedMessage(
                            eventId, order.getVenueId(), item.getSlotId(), order.getId(), SlotReleaseReason.MATCH_ABORT));
                }
            });
        }
        log.info("Aborted unfilled match room: roomId={}, refundedUsers={}", roomId, joinedList.size());
        return true;
    }

    public List<MatchPlayRoom> listMatchingRooms(Long venueId, LocalDate date, Integer eloScore) {
        LambdaQueryWrapper<MatchPlayRoom> wrapper = new LambdaQueryWrapper<MatchPlayRoom>()
                .eq(MatchPlayRoom::getStatus, MatchPlayRoom.STATUS_MATCHING)
                .orderByAsc(MatchPlayRoom::getStartTime);
        if (venueId != null) {
            wrapper.eq(MatchPlayRoom::getVenueId, venueId);
        }
        if (date != null) {
            wrapper.eq(MatchPlayRoom::getBookingDate, date);
        }
        if (eloScore != null) {
            wrapper.le(MatchPlayRoom::getMinEloScore, eloScore)
                    .ge(MatchPlayRoom::getMaxEloScore, eloScore);
        }
        return roomMapper.selectList(wrapper);
    }

    public MatchRoomDetailVO getRoomDetail(Long roomId) {
        MatchPlayRoom room = roomMapper.selectById(roomId);
        if (room == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "约球局不存在");
        }
        List<MatchPlayParticipant> participants = participantMapper.selectList(
                new LambdaQueryWrapper<MatchPlayParticipant>().eq(MatchPlayParticipant::getRoomId, roomId));
        return new MatchRoomDetailVO(room, participants);
    }

    public record MatchRoomDetailVO(MatchPlayRoom room, List<MatchPlayParticipant> participants) {
    }
}
