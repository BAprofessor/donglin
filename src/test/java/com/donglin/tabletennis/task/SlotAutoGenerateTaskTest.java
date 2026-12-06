package com.donglin.tabletennis.task;

import com.donglin.tabletennis.slot.SlotService;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SlotAutoGenerateTaskTest {

    @Mock
    private VenueMapper venueMapper;
    @Mock
    private SlotService slotService;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private SlotAutoGenerateTask task;

    @BeforeEach
    void setUp() {
        task = new SlotAutoGenerateTask(venueMapper, slotService, stringRedisTemplate);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), eq("1"), any(Duration.class))).thenReturn(true);
    }

    @Test
    void generatesTodayAndNextThreeDaysAndContinuesOnSingleDayFailure() {
        Venue venue = new Venue();
        venue.setId(1L);
        venue.setStatus(Venue.STATUS_OPEN);
        when(venueMapper.selectList(any())).thenReturn(List.of(venue));

        LocalDate today = LocalDate.now();
        when(slotService.generateDailySlots(1L, today, true))
                .thenReturn(new SlotService.GenerateResult(1L, today, 140, 140));
        when(slotService.generateDailySlots(1L, today.plusDays(1), true))
                .thenThrow(new RuntimeException("transient db error"));
        when(slotService.generateDailySlots(1L, today.plusDays(2), true))
                .thenReturn(new SlotService.GenerateResult(1L, today.plusDays(2), 140, 140));
        when(slotService.generateDailySlots(1L, today.plusDays(3), true))
                .thenReturn(new SlotService.GenerateResult(1L, today.plusDays(3), 140, 140));

        int created = task.ensureUpcomingSlots();

        assertEquals(420, created);
        verify(slotService, times(4)).generateDailySlots(eq(1L), any(LocalDate.class), eq(true));
        verify(stringRedisTemplate, times(4)).delete(anyString());
    }
}
