package com.donglin.tabletennis.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

/**
 * 每 5 分钟基于 MySQL 实际状态全量校准未来 N 天球台 BitMap。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BitmapReconcileTask {

    private final VenueMapper venueMapper;
    private final SlotBitmapService slotBitmapService;

    @Value("${donglin.bitmap.reconcile-days:7}")
    private int reconcileDays;

    @Scheduled(fixedDelay = 300_000L, initialDelay = 60_000L)
    public void reconcileBitmaps() {
        List<Venue> venues = venueMapper.selectList(
                new LambdaQueryWrapper<Venue>().eq(Venue::getStatus, Venue.STATUS_OPEN));
        LocalDate today = LocalDate.now();
        int updatedTables = 0;
        for (Venue venue : venues) {
            for (int offset = 0; offset < reconcileDays; offset++) {
                updatedTables += slotBitmapService.rebuildVenueDateBitmaps(venue.getId(), today.plusDays(offset));
            }
        }
        if (updatedTables > 0) {
            log.info("BitMap reconcile completed: venues={}, days={}, tablesRefreshed={}",
                    venues.size(), reconcileDays, updatedTables);
        }
    }
}
