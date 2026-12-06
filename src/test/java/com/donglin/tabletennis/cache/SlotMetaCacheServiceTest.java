package com.donglin.tabletennis.cache;

import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SlotMetaCacheServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private PingpongTableSlotMapper slotMapper;

    private SlotMetaCacheService cacheService;

    @BeforeEach
    void setUp() {
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        cacheService = new SlotMetaCacheService(stringRedisTemplate, slotMapper);
    }

    @Test
    void allCacheHitSkipsDatabaseCompletely() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        when(valueOperations.multiGet(List.of(
                RedisKeyConstants.slotMetaKey(201L),
                RedisKeyConstants.slotMetaKey(301L))))
                .thenReturn(List.of(
                        "1|2026-12-08|19:00|TABLE|HOT_ASYNC",
                        "1|2026-12-08|19:00|ROBOT|NORMAL_SYNC"));

        List<SlotMetaCacheService.SlotMeta> metas = cacheService.getSlotMetas(List.of(201L, 301L));

        assertEquals(2, metas.size());
        assertEquals(201L, metas.get(0).slotId());
        assertEquals(1L, metas.get(0).venueId());
        assertEquals(date, metas.get(0).bookingDate());
        assertEquals(LocalTime.of(19, 0), metas.get(0).startTime());
        assertEquals(PingpongTableSlot.RESOURCE_TABLE, metas.get(0).resourceType());
        assertEquals(PingpongTableSlot.MODE_HOT_ASYNC, metas.get(0).bookingMode());
        assertEquals(PingpongTableSlot.RESOURCE_ROBOT, metas.get(1).resourceType());
        verify(slotMapper, never()).selectOrderedByIds(anyList());
    }

    @Test
    void partialMissLoadsOnlyMissingIdsAndPipelinesBackfill() {
        RedisConnection connection = mock(RedisConnection.class);
        RedisStringCommands stringCommands = mock(RedisStringCommands.class);
        when(connection.stringCommands()).thenReturn(stringCommands);
        when(stringRedisTemplate.executePipelined(any(RedisCallback.class))).thenAnswer(inv -> {
            RedisCallback<?> cb = inv.getArgument(0);
            cb.doInRedis(connection);
            return List.of();
        });

        when(valueOperations.multiGet(List.of(
                RedisKeyConstants.slotMetaKey(201L),
                RedisKeyConstants.slotMetaKey(202L))))
                .thenReturn(Arrays.asList("1|2026-12-08|19:00|TABLE|HOT_ASYNC", null));

        PingpongTableSlot dbSlot = buildSlot(202L, 1L, LocalDate.of(2026, 12, 8), LocalTime.of(19, 30),
                PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_HOT_ASYNC);
        when(slotMapper.selectOrderedByIds(List.of(202L))).thenReturn(List.of(dbSlot));

        List<SlotMetaCacheService.SlotMeta> metas = cacheService.getSlotMetas(List.of(201L, 202L));

        assertEquals(2, metas.size());
        assertEquals(202L, metas.get(1).slotId());
        verify(slotMapper).selectOrderedByIds(List.of(202L));
        verify(stringCommands).setEx(
                eq(RedisKeyConstants.slotMetaKey(202L).getBytes(StandardCharsets.UTF_8)),
                anyLong(),
                eq("1|2026-12-08|19:30|TABLE|HOT_ASYNC".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void missingSlotWritesNullPlaceholderAndPreventsPenetration() {
        RedisConnection connection = mock(RedisConnection.class);
        RedisStringCommands stringCommands = mock(RedisStringCommands.class);
        when(connection.stringCommands()).thenReturn(stringCommands);
        when(stringRedisTemplate.executePipelined(any(RedisCallback.class))).thenAnswer(inv -> {
            RedisCallback<?> cb = inv.getArgument(0);
            cb.doInRedis(connection);
            return List.of();
        });

        when(valueOperations.multiGet(List.of(RedisKeyConstants.slotMetaKey(999L))))
                .thenReturn(Arrays.asList((String) null), List.of(SlotMetaCacheService.NULL_PLACEHOLDER));
        when(slotMapper.selectOrderedByIds(List.of(999L))).thenReturn(List.of());

        List<SlotMetaCacheService.SlotMeta> first = cacheService.getSlotMetas(List.of(999L));
        assertTrue(first.isEmpty());
        verify(stringCommands).setEx(
                eq(RedisKeyConstants.slotMetaKey(999L).getBytes(StandardCharsets.UTF_8)),
                eq(SlotMetaCacheService.NULL_TTL_SECONDS),
                eq(SlotMetaCacheService.NULL_PLACEHOLDER.getBytes(StandardCharsets.UTF_8)));

        List<SlotMetaCacheService.SlotMeta> second = cacheService.getSlotMetas(List.of(999L));
        assertTrue(second.isEmpty());
        verify(slotMapper).selectOrderedByIds(List.of(999L));
    }

    @Test
    void corruptedCacheEntryFallsBackToDbAndRepairs() {
        RedisConnection connection = mock(RedisConnection.class);
        RedisStringCommands stringCommands = mock(RedisStringCommands.class);
        when(connection.stringCommands()).thenReturn(stringCommands);
        when(stringRedisTemplate.executePipelined(any(RedisCallback.class))).thenAnswer(inv -> {
            RedisCallback<?> cb = inv.getArgument(0);
            cb.doInRedis(connection);
            return List.of();
        });

        when(valueOperations.multiGet(List.of(RedisKeyConstants.slotMetaKey(205L))))
                .thenReturn(List.of("corrupted|bad-payload"));

        PingpongTableSlot dbSlot = buildSlot(205L, 1L, LocalDate.of(2026, 12, 8), LocalTime.of(20, 0),
                PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_HOT_ASYNC);
        when(slotMapper.selectOrderedByIds(List.of(205L))).thenReturn(List.of(dbSlot));

        List<SlotMetaCacheService.SlotMeta> metas = cacheService.getSlotMetas(List.of(205L));

        assertEquals(1, metas.size());
        assertEquals(205L, metas.get(0).slotId());
        verify(slotMapper).selectOrderedByIds(List.of(205L));
        verify(stringCommands).setEx(
                eq(RedisKeyConstants.slotMetaKey(205L).getBytes(StandardCharsets.UTF_8)),
                anyLong(),
                eq("1|2026-12-08|20:00|TABLE|HOT_ASYNC".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void cacheSlotWritesJitteredTtl() {
        PingpongTableSlot slot = buildSlot(500L, 1L, LocalDate.of(2026, 12, 9), LocalTime.of(18, 0),
                PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_HOT_ASYNC);

        cacheService.cacheSlot(slot);

        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(
                eq(RedisKeyConstants.slotMetaKey(500L)),
                eq("1|2026-12-09|18:00|TABLE|HOT_ASYNC"),
                ttlCaptor.capture());
        long seconds = ttlCaptor.getValue().getSeconds();
        assertTrue(seconds >= SlotMetaCacheService.BASE_TTL_SECONDS
                        && seconds < SlotMetaCacheService.BASE_TTL_SECONDS + SlotMetaCacheService.JITTER_BOUND_SECONDS,
                "TTL 应带随机抖动: " + seconds);
    }

    private PingpongTableSlot buildSlot(
            Long id, Long venueId, LocalDate date, LocalTime startTime, String resourceType, String mode) {
        PingpongTableSlot s = new PingpongTableSlot();
        s.setId(id);
        s.setVenueId(venueId);
        s.setBookingDate(date);
        s.setStartTime(startTime);
        s.setResourceType(resourceType);
        s.setBookingMode(mode);
        return s;
    }
}
