package com.donglin.tabletennis.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.booking.BookingProgressConstants;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.mq.MqConsumeService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 预扣流水泄漏扫描与反向对账回补任务（每 30 秒执行）：
 * 解决“Redis Lua 预扣成功但 JVM 崩溃未发 MQ”导致的库存永久锁死问题。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PreDeductReconcileTask {

    private static final long FIXED_DELAY_MS = 30_000L;
    private static final long INITIAL_DELAY_MS = 30_000L;
    private static final long MILLIS_PER_SECOND = 1_000L;
    private static final int LEGACY_LOG_VALUE_PARTS = 2;
    private static final int FULL_LOG_VALUE_PARTS = 4;

    private final VenueMapper venueMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final BookingOrderMapper bookingOrderMapper;
    private final MqConsumeService mqConsumeService;
    private final StockLuaService stockLuaService;

    @Value("${donglin.reconcile.orphan-threshold-seconds:45}")
    private long orphanThresholdSeconds;

    @Scheduled(fixedDelay = FIXED_DELAY_MS, initialDelay = INITIAL_DELAY_MS)
    public void scanOrphanPreDeductLogs() {
        List<Venue> venues = venueMapper.selectList(
                new LambdaQueryWrapper<Venue>().eq(Venue::getStatus, Venue.STATUS_OPEN));
        long thresholdMs = orphanThresholdSeconds * MILLIS_PER_SECOND;
        for (Venue venue : venues) {
            reconcileVenue(venue.getId(), thresholdMs);
        }
    }

    /**
     * 对账单个球馆的预扣流水账本，返回本次清理或回补的孤儿流水数。
 *
 * @author donglin
     */
    public int reconcileVenue(long venueId, long thresholdMs) {
        String logKey = RedisKeyConstants.preDeductLogKey(venueId);
        Map<Object, Object> entries = stringRedisTemplate.opsForHash().entries(logKey);
        if (entries.isEmpty()) {
            return 0;
        }

        long now = System.currentTimeMillis();
        int handled = 0;

        for (Map.Entry<Object, Object> entry : entries.entrySet()) {
            String requestId = String.valueOf(entry.getKey());
            try {
                String value = String.valueOf(entry.getValue());
                String[] parts = value.split("\\|", -1);
                if (parts.length < LEGACY_LOG_VALUE_PARTS) {
                    continue;
                }
                long deductTs = Long.parseLong(parts[1]);
                if (now - deductTs < thresholdMs) {
                    continue;
                }

                List<Long> slotIds = Arrays.stream(parts[0].split(","))
                        .filter(s -> !s.isBlank())
                        .map(Long::parseLong)
                        .sorted()
                        .toList();
                Long userId = (parts.length >= FULL_LOG_VALUE_PARTS && !parts[2].isBlank())
                        ? Long.parseLong(parts[2])
                        : null;
                List<Long> robotSlotIds = (parts.length >= FULL_LOG_VALUE_PARTS && !parts[3].isBlank())
                        ? Arrays.stream(parts[3].split(","))
                                .filter(s -> !s.isBlank())
                                .map(Long::parseLong)
                                .sorted()
                                .toList()
                        : List.of();

                Long existingCount = bookingOrderMapper.selectCount(
                        new LambdaQueryWrapper<BookingOrder>().eq(BookingOrder::getRequestId, requestId));
                if (existingCount != null && existingCount > 0) {
                    // 订单已落地，只是删除流水失败，直接清理流水即可
                    stockLuaService.removePreDeductLog(venueId, requestId);
                    handled++;
                    continue;
                }

                // 订单不存在：向幂等表抢占 ABORTED_BY_RECONCILE 拦截权，严防迟到 MQ 二次落单导致超卖
                boolean claimed = mqConsumeService.tryClaim(
                        MqConstants.GROUP_BOOKING,
                        requestId,
                        MqConstants.DONGLIN_BOOKING_TOPIC,
                        MqConsumeRecord.STATUS_ABORTED_BY_RECONCILE);
                if (claimed) {
                    boolean compensated = stockLuaService.compensate(
                            venueId, userId, requestId, slotIds, robotSlotIds,
                            BookingProgressConstants.STATUS_FAILED, "系统对账已释放超时占位");
                    log.warn("Reconciled orphan pre-deduct log: venueId={}, requestId={}, compensated={}, slots={}, robotSlots={}",
                            venueId, requestId, compensated, slotIds, robotSlotIds);
                } else {
                    // 已被消费或已被拦截，仅清理残余流水
                    stockLuaService.removePreDeductLog(venueId, requestId);
                }
                handled++;
            } catch (Exception ex) {
                log.warn("Failed to reconcile pre-deduct log entry: venueId={}, requestId={}", venueId, requestId, ex);
            }
        }
        return handled;
    }
}
