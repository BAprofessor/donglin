package com.donglin.tabletennis.task;

import com.donglin.tabletennis.booking.BookingProgressConstants;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.mq.MqConsumeService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PreDeductReconcileTaskTest {

    @Mock
    private VenueMapper venueMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private HashOperations<String, Object, Object> hashOperations;
    @Mock
    private BookingOrderMapper bookingOrderMapper;
    @Mock
    private MqConsumeService mqConsumeService;
    @Mock
    private StockLuaService stockLuaService;

    private PreDeductReconcileTask task;

    @BeforeEach
    void setUp() {
        task = new PreDeductReconcileTask(
                venueMapper, stringRedisTemplate, bookingOrderMapper, mqConsumeService, stockLuaService);
        when(stringRedisTemplate.opsForHash()).thenReturn(hashOperations);
    }

    @Test
    void reconcilesFourPartLogWithRobotSlotsAndLegacyTwoPartLog() {
        long oldTs = System.currentTimeMillis() - 120_000L;
        when(hashOperations.entries(RedisKeyConstants.preDeductLogKey(1L))).thenReturn(Map.of(
                "req-new", "201,301|" + oldTs + "|1001|301",
                "req-legacy", "202|" + oldTs
        ));
        when(bookingOrderMapper.selectCount(any())).thenReturn(0L);
        when(mqConsumeService.tryClaim(
                eq(MqConstants.GROUP_BOOKING), anyString(), eq(MqConstants.DONGLIN_BOOKING_TOPIC),
                eq(MqConsumeRecord.STATUS_ABORTED_BY_RECONCILE))).thenReturn(true);
        when(stockLuaService.compensate(any(Long.class), any(), anyString(), any(), any(), anyString(), anyString()))
                .thenReturn(true);

        int handled = task.reconcileVenue(1L, 0L);

        assertEquals(2, handled);
        verify(stockLuaService).compensate(
                1L, 1001L, "req-new", List.of(201L, 301L), List.of(301L),
                BookingProgressConstants.STATUS_FAILED, "系统对账已释放超时占位");
        verify(stockLuaService).compensate(
                1L, null, "req-legacy", List.of(202L), List.of(),
                BookingProgressConstants.STATUS_FAILED, "系统对账已释放超时占位");
    }
}
