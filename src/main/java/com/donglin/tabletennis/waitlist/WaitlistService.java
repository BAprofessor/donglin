package com.donglin.tabletennis.waitlist;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.mq.MqConsumeService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.mq.mapper.MqConsumeRecordMapper;
import com.donglin.tabletennis.mq.message.SlotReleasedMessage;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * 热门球台 ZSet 候补排队与顺序自动递补服务。
 *
 * @author donglin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WaitlistService {

    private static final long WAITLIST_CUTOFF_BEFORE_START_HOURS = 1L;

    private final PingpongTableSlotMapper slotMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final WaitlistOrderMapper waitlistOrderMapper;
    private final SysUserMapper sysUserMapper;
    private final SnowflakeIdGenerator idGenerator;
    private final StringRedisTemplate stringRedisTemplate;
    private final StockLuaService stockLuaService;
    private final SlotBitmapService slotBitmapService;
    private final BookingCoreService bookingCoreService;
    private final MqConsumeService mqConsumeService;
    private final MqConsumeRecordMapper consumeRecordMapper;
    private final MqProducerService mqProducerService;
    private final TransactionTemplate transactionTemplate;

    /**
     * 加入热门球台候补排队池：冻结金额 -> 落库 waitlist_order -> 提交后压入 Redis ZSet。
     */
    @Transactional(rollbackFor = Exception.class)
    public WaitlistJoinResult joinWaitlist(Long userId, String requestId, Long slotId) {
        PingpongTableSlot slot = slotMapper.selectById(slotId);
        if (slot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "目标时间槽不存在");
        }
        if (!PingpongTableSlot.RESOURCE_TABLE.equals(slot.getResourceType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "共享发球机暂不支持候补排队");
        }
        if (PingpongTableSlot.STATUS_OFFLINE.equals(slot.getStatus())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "该时段暂未开放预订");
        }
        if (slot.getAvailableStock() != null && slot.getAvailableStock() > 0) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "当前球台仍有空闲库存，请直接预订");
        }
        if (orderItemMapper.countActiveUserHoldingSlot(userId, slotId) > 0) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "您已预订或参与该时段，无需加入候补");
        }

        LocalDateTime slotStart = LocalDateTime.of(slot.getBookingDate(), slot.getStartTime());
        LocalDateTime expireTime = slotStart.minusHours(WAITLIST_CUTOFF_BEFORE_START_HOURS);
        if (!expireTime.isAfter(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "距离开赛不足1小时，已停止候补");
        }

        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        if (sysUserMapper.deductBalance(userId, slot.getPrice()) == 0) {
            throw new BusinessException(ErrorCode.BALANCE_INSUFFICIENT);
        }

        long waitlistId = idGenerator.nextId();
        WaitlistOrder waitlist = new WaitlistOrder();
        waitlist.setId(waitlistId);
        waitlist.setRequestId(requestId);
        waitlist.setUserId(userId);
        waitlist.setVenueId(slot.getVenueId());
        waitlist.setSlotId(slotId);
        waitlist.setActiveKey(slotId);
        waitlist.setFrozenAmount(slot.getPrice());
        waitlist.setStatus(WaitlistOrder.STATUS_WAITING);
        waitlist.setExpireTime(expireTime);

        try {
            waitlistOrderMapper.insert(waitlist);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.WAITLIST_ALREADY_EXISTS);
        }

        double score = WaitlistScoreCalculator.calculateScore(Instant.now(), user.getCreditScore());
        String zsetKey = RedisKeyConstants.waitlistKey(slotId);
        Instant expireInstant = slotStart.atZone(ZoneId.systemDefault()).toInstant();
        Long ahead = stringRedisTemplate.opsForZSet().count(zsetKey, Double.NEGATIVE_INFINITY, score);

        mqProducerService.runAfterCommit(() -> {
            stringRedisTemplate.opsForZSet().add(zsetKey, String.valueOf(waitlistId), score);
            stringRedisTemplate.expireAt(zsetKey, expireInstant);
        });

        return new WaitlistJoinResult(waitlistId, slotId, score, ahead == null ? 1L : ahead + 1L);
    }

    /**
     * 取消候补并退还冻结金额。
     */
    @Transactional(rollbackFor = Exception.class)
    public WaitlistOrder cancelWaitlist(Long userId, Long waitlistId) {
        WaitlistOrder waitlist = waitlistOrderMapper.selectById(waitlistId);
        if (waitlist == null || !Objects.equals(waitlist.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "候补单不存在");
        }
        int updated = waitlistOrderMapper.markCancelled(waitlistId, userId);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "当前候补单状态不允许取消");
        }
        sysUserMapper.refundBalance(userId, waitlist.getFrozenAmount());

        mqProducerService.runAfterCommit(() ->
                stringRedisTemplate.opsForZSet().remove(
                        RedisKeyConstants.waitlistKey(waitlist.getSlotId()),
                        String.valueOf(waitlistId)));
        return waitlistOrderMapper.selectById(waitlistId);
    }

    /**
     * 单线程顺序处理某个 slotId 的释放事件：
     * 优先只读窥视 Redis ZSet 队头候补并在 DB 事务提交后执行 ZREM（防止事务异常回滚丢队）；
     * 队列为空时归还公海池库存与 BitMap。
     */
    public void handleSlotReleased(SlotReleasedMessage msg) {
        Long alreadyClaimed = consumeRecordMapper.selectCount(
                new LambdaQueryWrapper<MqConsumeRecord>()
                        .eq(MqConsumeRecord::getConsumerGroup, MqConstants.GROUP_WAITLIST)
                        .eq(MqConsumeRecord::getBusinessKey, msg.getReleaseEventId()));
        if (alreadyClaimed != null && alreadyClaimed > 0) {
            return;
        }

        PingpongTableSlot slot = slotMapper.selectById(msg.getSlotId());
        if (slot == null) {
            return;
        }

        if (PingpongTableSlot.RESOURCE_TABLE.equals(slot.getResourceType())) {
            while (true) {
                Long waitlistId = stockLuaService.peekTopWaitlistId(slot.getId());
                if (waitlistId == null) {
                    break;
                }
                FulfillAttempt attempt = tryFulfillWaitlistInTx(waitlistId, slot, msg.getReleaseEventId());
                if (attempt.outcome() == FulfillOutcome.FULFILLED) {
                    removeWaitlistAfterCommit(slot.getId(), waitlistId);
                    BookingOrder fulfilledOrder = attempt.order();
                    log.info("Waitlist auto-fulfilled: waitlistId={}, slotId={}, newOrderId={}, userId={}",
                            waitlistId, slot.getId(), fulfilledOrder.getId(), fulfilledOrder.getUserId());
                    return;
                }
                if (attempt.outcome() == FulfillOutcome.ALREADY_CONSUMED) {
                    return;
                }
                // SKIPPED（已取消/已过期/不存在）：清理该无效队头后再看下一位（若 Redis 异常直接抛出触发 MQ 重试，防止死循环）
                stockLuaService.removeWaitlistId(slot.getId(), waitlistId);
            }
        }

        // 无有效候补（或为发球机资源）：正式归还公海池库存 + Redis + BitMap
        restoreSlotToPublicPoolInTx(slot, msg.getReleaseEventId());
    }

    private FulfillAttempt tryFulfillWaitlistInTx(Long waitlistId, PingpongTableSlot slot, String releaseEventId) {
        FulfillAttempt result = transactionTemplate.execute(status -> {
            WaitlistOrder waitlist = waitlistOrderMapper.selectById(waitlistId);
            if (waitlist == null || !WaitlistOrder.STATUS_WAITING.equals(waitlist.getStatus())) {
                return new FulfillAttempt(FulfillOutcome.SKIPPED, null);
            }
            if (!waitlist.getExpireTime().isAfter(LocalDateTime.now())) {
                if (waitlistOrderMapper.markExpiredIfPast(waitlistId) > 0) {
                    sysUserMapper.refundBalance(waitlist.getUserId(), waitlist.getFrozenAmount());
                }
                return new FulfillAttempt(FulfillOutcome.SKIPPED, null);
            }

            if (!mqConsumeService.tryClaim(
                    MqConstants.GROUP_WAITLIST,
                    releaseEventId,
                    MqConstants.DONGLIN_WAITLIST_TOPIC,
                    MqConsumeRecord.STATUS_SUCCESS)) {
                return new FulfillAttempt(FulfillOutcome.ALREADY_CONSUMED, null);
            }

            BookingOrder order = bookingCoreService.createWaitlistFulfilledOrderInTx(
                    waitlistId, waitlist.getUserId(), slot, waitlist.getFrozenAmount());
            int rows = waitlistOrderMapper.markFulfilled(waitlistId, order.getId());
            if (rows == 0) {
                status.setRollbackOnly();
                return new FulfillAttempt(FulfillOutcome.SKIPPED, null);
            }
            return new FulfillAttempt(FulfillOutcome.FULFILLED, order);
        });
        return result == null ? new FulfillAttempt(FulfillOutcome.SKIPPED, null) : result;
    }

    private void removeWaitlistAfterCommit(long slotId, long waitlistId) {
        try {
            stockLuaService.removeWaitlistId(slotId, waitlistId);
        } catch (Exception ex) {
            log.warn("Failed to remove fulfilled waitlistId={} from ZSet for slotId={}, will be lazily evicted on next peek",
                    waitlistId, slotId, ex);
        }
    }

    private enum FulfillOutcome {
        FULFILLED,
        ALREADY_CONSUMED,
        SKIPPED
    }

    private record FulfillAttempt(FulfillOutcome outcome, BookingOrder order) {
    }

    private void restoreSlotToPublicPoolInTx(PingpongTableSlot slot, String releaseEventId) {
        Boolean restored = transactionTemplate.execute(status -> {
            if (!mqConsumeService.tryClaim(
                    MqConstants.GROUP_WAITLIST,
                    releaseEventId,
                    MqConstants.DONGLIN_WAITLIST_TOPIC,
                    MqConsumeRecord.STATUS_SUCCESS)) {
                return Boolean.FALSE;
            }
            slotMapper.batchRestoreStock(List.of(slot.getId()));
            return Boolean.TRUE;
        });

        if (Boolean.TRUE.equals(restored)) {
            stockLuaService.restoreStockIfPresent(slot.getVenueId(), slot.getId());
            if (PingpongTableSlot.RESOURCE_TABLE.equals(slot.getResourceType())) {
                slotBitmapService.setSlotOccupied(
                        slot.getVenueId(), slot.getBookingDate(), slot.getTableId(), slot.getSlotIndex(), false);
            }
            log.info("Restored released slot to public pool: slotId={}, venueId={}, reasonEvent={}",
                    slot.getId(), slot.getVenueId(), releaseEventId);
        }
    }

    public List<WaitlistOrder> listMyWaitlists(Long userId) {
        return waitlistOrderMapper.selectList(
                new LambdaQueryWrapper<WaitlistOrder>()
                        .eq(WaitlistOrder::getUserId, userId)
                        .orderByDesc(WaitlistOrder::getCreateTime));
    }

    public WaitlistRankVO getQueueRank(Long userId, Long slotId) {
        WaitlistOrder waitlist = waitlistOrderMapper.selectOne(
                new LambdaQueryWrapper<WaitlistOrder>()
                        .eq(WaitlistOrder::getUserId, userId)
                        .eq(WaitlistOrder::getActiveKey, slotId));
        String key = RedisKeyConstants.waitlistKey(slotId);
        Long total = stringRedisTemplate.opsForZSet().zCard(key);
        if (waitlist == null) {
            return new WaitlistRankVO(slotId, null, null, total == null ? 0L : total);
        }
        Long rank = stringRedisTemplate.opsForZSet().rank(key, String.valueOf(waitlist.getId()));
        return new WaitlistRankVO(slotId, waitlist.getId(), rank == null ? null : rank + 1, total == null ? 0L : total);
    }

    public record WaitlistJoinResult(Long waitlistId, Long slotId, double score, Long currentRank) {
    }

    public record WaitlistRankVO(Long slotId, Long waitlistId, Long rank, Long totalWaiting) {
    }
}
