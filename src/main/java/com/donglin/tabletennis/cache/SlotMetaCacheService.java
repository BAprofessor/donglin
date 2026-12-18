package com.donglin.tabletennis.cache;

import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 时间槽只读元数据缓存（Cache-Aside）：支持空值防穿透、随机 TTL 抖动防雪崩及脏缓存回源修复。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlotMetaCacheService {

    static final String NULL_PLACEHOLDER = "__NULL__";
    static final long BASE_TTL_SECONDS = Duration.ofDays(8).getSeconds();
    static final int JITTER_BOUND_SECONDS = 3601;
    static final long NULL_TTL_SECONDS = 60L;
    private static final int EXPECTED_PARTS = 5;

    private final StringRedisTemplate stringRedisTemplate;
    private final PingpongTableSlotMapper slotMapper;

    public List<SlotMeta> getSlotMetas(List<Long> sortedSlotIds) {
        if (sortedSlotIds == null || sortedSlotIds.isEmpty()) {
            return List.of();
        }
        List<String> keys = sortedSlotIds.stream().map(RedisKeyConstants::slotMetaKey).toList();
        List<String> cachedList = stringRedisTemplate.opsForValue().multiGet(keys);

        Map<Long, SlotMeta> metaMap = HashMap.newHashMap(sortedSlotIds.size());
        List<Long> missIds = new ArrayList<>();
        for (int i = 0; i < sortedSlotIds.size(); i++) {
            Long slotId = sortedSlotIds.get(i);
            String raw = (cachedList != null && i < cachedList.size()) ? cachedList.get(i) : null;
            if (NULL_PLACEHOLDER.equals(raw)) {
                continue;
            }
            SlotMeta parsed = raw == null ? null : decode(slotId, raw);
            if (parsed != null) {
                metaMap.put(slotId, parsed);
            } else {
                missIds.add(slotId);
            }
        }

        if (!missIds.isEmpty()) {
            List<SlotMeta> found = slotMapper.selectOrderedByIds(missIds).stream()
                    .map(SlotMetaCacheService::toMeta).toList();
            found.forEach(m -> metaMap.put(m.slotId(), m));
            List<Long> notFoundIds = missIds.stream().filter(id -> !metaMap.containsKey(id)).toList();
            writeMetasToRedis(found, notFoundIds);
        }
        return sortedSlotIds.stream().map(metaMap::get).filter(Objects::nonNull).toList();
    }

    public void cacheSlots(List<PingpongTableSlot> slots) {
        if (slots == null || slots.isEmpty()) {
            return;
        }
        List<SlotMeta> metas = slots.stream()
                .filter(s -> s != null && s.getId() != null)
                .map(SlotMetaCacheService::toMeta).toList();
        writeMetasToRedis(metas, List.of());
    }

    public void cacheSlot(PingpongTableSlot slot) {
        if (slot == null || slot.getId() == null) {
            return;
        }
        SlotMeta meta = toMeta(slot);
        stringRedisTemplate.opsForValue().set(
                RedisKeyConstants.slotMetaKey(meta.slotId()),
                encode(meta),
                Duration.ofSeconds(nextJitteredTtlSeconds()));
    }

    static SlotMeta toMeta(PingpongTableSlot s) {
        return new SlotMeta(s.getId(), s.getVenueId(), s.getBookingDate(), s.getStartTime(),
                s.getResourceType(), s.getBookingMode());
    }

    static String encode(SlotMeta m) {
        return m.venueId() + "|" + m.bookingDate() + "|" + m.startTime() + "|" + m.resourceType() + "|" + m.bookingMode();
    }

    static SlotMeta decode(Long slotId, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length != EXPECTED_PARTS || parts[3].isBlank() || parts[4].isBlank()) {
            log.warn("Invalid cached slot meta format for slotId={}, raw={}, fallback to DB", slotId, raw);
            return null;
        }
        try {
            return new SlotMeta(slotId, Long.parseLong(parts[0]), LocalDate.parse(parts[1]),
                    LocalTime.parse(parts[2]), parts[3], parts[4]);
        } catch (Exception ex) {
            log.warn("Failed to parse cached slot meta for slotId={}, raw={}, fallback to DB", slotId, raw, ex);
            return null;
        }
    }

    private void writeMetasToRedis(List<SlotMeta> metas, List<Long> notFoundIds) {
        if (metas.isEmpty() && notFoundIds.isEmpty()) {
            return;
        }
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (SlotMeta meta : metas) {
                connection.stringCommands().setEx(
                        RedisKeyConstants.slotMetaKey(meta.slotId()).getBytes(StandardCharsets.UTF_8),
                        nextJitteredTtlSeconds(),
                        encode(meta).getBytes(StandardCharsets.UTF_8));
            }
            byte[] nullVal = NULL_PLACEHOLDER.getBytes(StandardCharsets.UTF_8);
            for (Long missingId : notFoundIds) {
                connection.stringCommands().setEx(
                        RedisKeyConstants.slotMetaKey(missingId).getBytes(StandardCharsets.UTF_8),
                        NULL_TTL_SECONDS, nullVal);
            }
            return null;
        });
    }

    private long nextJitteredTtlSeconds() {
        return BASE_TTL_SECONDS + ThreadLocalRandom.current().nextInt(JITTER_BOUND_SECONDS);
    }

    public record SlotMeta(
            Long slotId, Long venueId, LocalDate bookingDate, LocalTime startTime,
            String resourceType, String bookingMode) {}
}
