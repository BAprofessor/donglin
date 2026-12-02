package com.donglin.tabletennis.cache;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import com.donglin.tabletennis.venue.vo.VenueDetailVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 球馆详情缓存服务：带空值防穿透与随机 TTL 偏移防雪崩。
 *
 * @author donglin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VenueCacheService {

    static final String NULL_PLACEHOLDER = "__NULL__";
    static final long BASE_TTL_SECONDS = 1800L;
    static final int JITTER_BOUND_SECONDS = 301;
    static final long NULL_TTL_SECONDS = 60L;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final VenueMapper venueMapper;
    private final PingpongTableMapper pingpongTableMapper;

    public VenueDetailVO getVenueDetail(long venueId) {
        String key = RedisKeyConstants.venueDetailKey(venueId);
        String cached = stringRedisTemplate.opsForValue().get(key);
        if (NULL_PLACEHOLDER.equals(cached)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "球馆不存在");
        }
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, VenueDetailVO.class);
            } catch (JsonProcessingException ex) {
                log.warn("Failed to deserialize cached venue detail for venueId={}, fallback to DB", venueId, ex);
            }
        }

        Venue venue = venueMapper.selectById(venueId);
        if (venue == null) {
            stringRedisTemplate.opsForValue().set(key, NULL_PLACEHOLDER, Duration.ofSeconds(NULL_TTL_SECONDS));
            throw new BusinessException(ErrorCode.NOT_FOUND, "球馆不存在");
        }

        List<PingpongTable> tables = pingpongTableMapper.selectList(
                new LambdaQueryWrapper<PingpongTable>()
                        .eq(PingpongTable::getVenueId, venueId)
                        .eq(PingpongTable::getStatus, PingpongTable.STATUS_ACTIVE)
                        .orderByAsc(PingpongTable::getTableNo));

        VenueDetailVO detail = new VenueDetailVO(venue, tables);
        try {
            String json = objectMapper.writeValueAsString(detail);
            long ttl = BASE_TTL_SECONDS + ThreadLocalRandom.current().nextInt(JITTER_BOUND_SECONDS);
            stringRedisTemplate.opsForValue().set(key, json, Duration.ofSeconds(ttl));
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize venue detail for venueId={}", venueId, ex);
        }
        return detail;
    }

    public void evictVenueDetail(long venueId) {
        stringRedisTemplate.delete(RedisKeyConstants.venueDetailKey(venueId));
    }
}
