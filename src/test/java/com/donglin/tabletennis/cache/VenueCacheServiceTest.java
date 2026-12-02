package com.donglin.tabletennis.cache;

import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import com.donglin.tabletennis.venue.vo.VenueDetailVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VenueCacheServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private VenueMapper venueMapper;
    @Mock
    private PingpongTableMapper pingpongTableMapper;

    private ObjectMapper objectMapper;
    private VenueCacheService venueCacheService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        venueCacheService = new VenueCacheService(stringRedisTemplate, objectMapper, venueMapper, pingpongTableMapper);
    }

    @Test
    void cacheMissLoadsFromDbAndSetsJitteredTtl() {
        String key = RedisKeyConstants.venueDetailKey(1L);
        when(valueOperations.get(key)).thenReturn(null);

        Venue venue = new Venue();
        venue.setId(1L);
        venue.setName("动邻CBD店");
        PingpongTable table = new PingpongTable();
        table.setId(10L);
        table.setVenueId(1L);
        table.setTableNo("01");
        table.setBaseSlotPrice(new BigDecimal("40.00"));

        when(venueMapper.selectById(1L)).thenReturn(venue);
        when(pingpongTableMapper.selectList(any())).thenReturn(List.of(table));

        VenueDetailVO result = venueCacheService.getVenueDetail(1L);
        assertEquals("动邻CBD店", result.getVenue().getName());
        assertEquals(1, result.getTables().size());

        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(eq(key), anyString(), ttlCaptor.capture());
        long seconds = ttlCaptor.getValue().getSeconds();
        assertTrue(seconds >= 1800 && seconds <= 2100, "TTL 应带 0~300s 随机偏移: " + seconds);
    }

    @Test
    void missingVenueWritesNullPlaceholderAndPreventsPenetration() {
        String key = RedisKeyConstants.venueDetailKey(999L);
        when(valueOperations.get(key)).thenReturn(null, VenueCacheService.NULL_PLACEHOLDER);
        when(venueMapper.selectById(999L)).thenReturn(null);

        BusinessException first = assertThrows(BusinessException.class, () -> venueCacheService.getVenueDetail(999L));
        assertEquals(ErrorCode.NOT_FOUND, first.getErrorCode());
        verify(valueOperations).set(key, VenueCacheService.NULL_PLACEHOLDER, Duration.ofSeconds(60));

        BusinessException second = assertThrows(BusinessException.class, () -> venueCacheService.getVenueDetail(999L));
        assertEquals(ErrorCode.NOT_FOUND, second.getErrorCode());
        verify(venueMapper, times(1)).selectById(999L);
    }
}
