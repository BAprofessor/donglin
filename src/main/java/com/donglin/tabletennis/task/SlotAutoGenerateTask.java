package com.donglin.tabletennis.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.slot.SlotService;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

/**
 * 启动检查 + 每日定时自动生成未来 N 天号源任务，确保球馆每日可约时间槽不断档。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SlotAutoGenerateTask {

    private static final Duration LOCK_TTL = Duration.ofSeconds(30);

    private final VenueMapper venueMapper;
    private final SlotService slotService;
    private final StringRedisTemplate stringRedisTemplate;

    @Value("${donglin.slot.auto-generate-enabled:true}")
    private boolean enabled = true;

    @Value("${donglin.slot.auto-generate-ahead-days:3}")
    private int aheadDays = 3;

    @Value("${donglin.slot.auto-generate-hot:true}")
    private boolean markGoldenHoursHot = true;

    @EventListener(ApplicationReadyEvent.class)
    public void ensureUpcomingSlotsOnStartup() {
        ensureUpcomingSlots();
    }

    @Scheduled(cron = "${donglin.slot.auto-generate-cron:0 5 0 * * ?}")
    public void ensureUpcomingSlotsDaily() {
        ensureUpcomingSlots();
    }

    /**
     * 为所有营业中球馆补齐今天起未来 aheadDays 天（共 aheadDays + 1 天）的时间槽。
     *
     * @return 本次实际新建的时间槽总数
     */
    public int ensureUpcomingSlots() {
        if (!enabled) {
            return 0;
        }
        int safeAheadDays = Math.max(0, aheadDays);
        List<Venue> venues = venueMapper.selectList(
                new LambdaQueryWrapper<Venue>().eq(Venue::getStatus, Venue.STATUS_OPEN));
        LocalDate today = LocalDate.now();
        int totalCreated = 0;

        for (Venue venue : venues) {
            for (int offset = 0; offset <= safeAheadDays; offset++) {
                LocalDate targetDate = today.plusDays(offset);
                String lockKey = RedisKeyConstants.slotAutoGenerateLockKey(venue.getId(), targetDate);
                Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, "1", LOCK_TTL);
                if (!Boolean.TRUE.equals(locked)) {
                    continue;
                }
                try {
                    SlotService.GenerateResult result =
                            slotService.generateDailySlots(venue.getId(), targetDate, markGoldenHoursHot);
                    totalCreated += result.createdSlots();
                } catch (Exception ex) {
                    log.warn("Auto generate slots failed: venueId={}, date={}", venue.getId(), targetDate, ex);
                } finally {
                    try {
                        stringRedisTemplate.delete(lockKey);
                    } catch (Exception ex) {
                        log.debug("Failed to release auto-generate lock: {}", lockKey, ex);
                    }
                }
            }
        }

        if (totalCreated > 0) {
            log.info("Auto generated upcoming slots: venues={}, aheadDays={}, createdSlots={}",
                    venues.size(), safeAheadDays, totalCreated);
        }
        return totalCreated;
    }
}
