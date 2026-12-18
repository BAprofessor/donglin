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
 * 预扣流水泄漏扫描与反向对账回补任务（每 30 秒执行）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PreDeductReconcileTask {

    private final VenueMapper venueMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final BookingOrderMapper bookingOrderMapper;
    private final MqConsumeService mqConsumeService;
    private final StockLuaService stockLuaService;

    @Value("${donglin.reconcile.orphan-threshold-seconds:45}")
    private long orphanThresholdSeconds;

    @Scheduled(fixedDelay = 30_000L, initialDelay = 30_000L)
    public void scanOrphanPreDeductLogs() {
        List<Venue> venues = venueMapper.selectList(
                new LambdaQueryWrapper<Venue>().eq(Venue::getStatus, Venue.STATUS_OPEN));
        long thresholdMs = orphanThresholdSeconds * 1_000L;
        for (Venue venue : venues) {
            reconcileVenue(venue.getId(), thresholdMs);
        }
    }

    public int reconcileVenue(long venueId, long thresholdMs) {
        Map<Object, Object> entries = stringRedisTemplate.opsForHash().entries(RedisKeyConstants.preDeductLogKey(venueId));
        if (entries.isEmpty()) {
            return 0;
        }
        long now = System.currentTimeMillis();
        int handled = 0;

        for (Map.Entry<Object, Object> entry : entries.entrySet()) {
            String requestId = String.valueOf(entry.getKey());
            try {
                String[] parts = String.valueOf(entry.getValue()).split("\\|", -1);
                if (parts.length < 2 || now - Long.parseLong(parts[1]) < thresholdMs) {
                    continue;
                }
                List<Long> slotIds = parseSortedIds(parts[0]);
                Long userId = (parts.length >= 4 && !parts[2].isBlank()) ? Long.parseLong(parts[2]) : null;
                List<Long> robotSlotIds = (parts.length >= 4 && !parts[3].isBlank()) ? parseSortedIds(parts[3]) : List.of();

                Long existingCount = bookingOrderMapper.selectCount(
                        new LambdaQueryWrapper<BookingOrder>().eq(BookingOrder::getRequestId, requestId));
                if (existingCount != null && existingCount > 0) {
                    stockLuaService.removePreDeductLog(venueId, requestId);
                    handled++;
                    continue;
                }

                boolean claimed = mqConsumeService.tryClaim(
                        MqConstants.GROUP_BOOKING, requestId,
                        MqConstants.DONGLIN_BOOKING_TOPIC, MqConsumeRecord.STATUS_ABORTED_BY_RECONCILE);
                if (claimed) {
                    boolean compensated = stockLuaService.compensate(
                            venueId, userId, requestId, slotIds, robotSlotIds,
                            BookingProgressConstants.STATUS_FAILED, "系统对账已释放超时占位");
                    log.warn("Reconciled orphan pre-deduct log: venueId={}, requestId={}, compensated={}, slots={}, robotSlots={}",
                            venueId, requestId, compensated, slotIds, robotSlotIds);
                } else {
                    stockLuaService.removePreDeductLog(venueId, requestId);
                }
                handled++;
            } catch (Exception ex) {
                log.warn("Failed to reconcile pre-deduct log entry: venueId={}, requestId={}", venueId, requestId, ex);
            }
        }
        return handled;
    }

    private static List<Long> parseSortedIds(String csv) {
        return Arrays.stream(csv.split(",")).filter(s -> !s.isBlank()).map(Long::parseLong).sorted().toList();
    }
}
