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
import java.util.concurrent.ThreadLocalRandom;

/**
 * 时间槽只读元数据缓存（Cache-Aside）：
 * 用于预订路由入口零 DB 读完成归属校验、过期校验、发球机识别与冷热分流，
 * 支持空值占位防穿透、随机 TTL 抖动防雪崩及脏缓存自动回源修复。
 *
 * @author donglin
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

    /**
     * 批量获取时间槽元数据：优先 Redis MGET，仅对未命中或脏数据回源查库并 Pipeline 回填。
     */
    public List<SlotMeta> getSlotMetas(List<Long> sortedSlotIds) {
        if (sortedSlotIds == null || sortedSlotIds.isEmpty()) {
            return List.of();
        }

        List<String> keys = sortedSlotIds.stream()
                .map(RedisKeyConstants::slotMetaKey)
                .toList();
        List<String> cachedList = stringRedisTemplate.opsForValue().multiGet(keys);

        Map<Long, SlotMeta> metaMap = HashMap.newHashMap(sortedSlotIds.size());
        List<Long> missIds = new ArrayList<>();

        for (int i = 0; i < sortedSlotIds.size(); i++) {
            Long slotId = sortedSlotIds.get(i);
            String raw = (cachedList != null && i < cachedList.size()) ? cachedList.get(i) : null;
            if (NULL_PLACEHOLDER.equals(raw)) {
                continue;
            }
            if (raw != null) {
                SlotMeta parsed = decode(slotId, raw);
                if (parsed != null) {
                    metaMap.put(slotId, parsed);
                    continue;
                }
            }
            missIds.add(slotId);
        }

        if (!missIds.isEmpty()) {
            List<PingpongTableSlot> dbSlots = slotMapper.selectOrderedByIds(missIds);
            List<SlotMeta> foundToCache = new ArrayList<>(dbSlots.size());
            Map<Long, SlotMeta> dbMetaMap = HashMap.newHashMap(dbSlots.size());
            for (PingpongTableSlot slot : dbSlots) {
                SlotMeta meta = toMeta(slot);
                metaMap.put(meta.slotId(), meta);
                dbMetaMap.put(meta.slotId(), meta);
                foundToCache.add(meta);
            }
            List<Long> notFoundIds = new ArrayList<>();
            for (Long missId : missIds) {
                if (!dbMetaMap.containsKey(missId)) {
                    notFoundIds.add(missId);
                }
            }
            writeMetasToRedis(foundToCache, notFoundIds);
        }

        List<SlotMeta> orderedResult = new ArrayList<>(metaMap.size());
        for (Long slotId : sortedSlotIds) {
            SlotMeta meta = metaMap.get(slotId);
            if (meta != null) {
                orderedResult.add(meta);
            }
        }
        return orderedResult;
    }

    /**
     * 批量写入/刷新时间槽元数据缓存（用于号源生成后预热）。
     */
    public void cacheSlots(List<PingpongTableSlot> slots) {
        if (slots == null || slots.isEmpty()) {
            return;
        }
        List<SlotMeta> metas = slots.stream()
                .filter(s -> s != null && s.getId() != null)
                .map(SlotMetaCacheService::toMeta)
                .toList();
        if (metas.isEmpty()) {
            return;
        }
        writeMetasToRedis(metas, List.of());
    }

    /**
     * 单条写入/刷新时间槽元数据缓存（用于管理员调整时段模式/状态后同步刷新）。
     */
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

    static SlotMeta toMeta(PingpongTableSlot slot) {
        return new SlotMeta(
                slot.getId(),
                slot.getVenueId(),
                slot.getBookingDate(),
                slot.getStartTime(),
                slot.getResourceType(),
                slot.getBookingMode());
    }

    static String encode(SlotMeta meta) {
        return meta.venueId()
                + "|" + meta.bookingDate()
                + "|" + meta.startTime()
                + "|" + meta.resourceType()
                + "|" + meta.bookingMode();
    }

    static SlotMeta decode(Long slotId, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length != EXPECTED_PARTS) {
            log.warn("Invalid cached slot meta format for slotId={}, raw={}, fallback to DB", slotId, raw);
            return null;
        }
        try {
            Long venueId = Long.parseLong(parts[0]);
            LocalDate bookingDate = LocalDate.parse(parts[1]);
            LocalTime startTime = LocalTime.parse(parts[2]);
            String resourceType = parts[3];
            String bookingMode = parts[4];
            if (resourceType.isBlank() || bookingMode.isBlank()) {
                log.warn("Blank enum field in cached slot meta for slotId={}, raw={}, fallback to DB", slotId, raw);
                return null;
            }
            return new SlotMeta(slotId, venueId, bookingDate, startTime, resourceType, bookingMode);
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
                byte[] rawKey = RedisKeyConstants.slotMetaKey(meta.slotId()).getBytes(StandardCharsets.UTF_8);
                byte[] rawVal = encode(meta).getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().setEx(rawKey, nextJitteredTtlSeconds(), rawVal);
            }
            byte[] nullVal = NULL_PLACEHOLDER.getBytes(StandardCharsets.UTF_8);
            for (Long missingId : notFoundIds) {
                byte[] rawKey = RedisKeyConstants.slotMetaKey(missingId).getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().setEx(rawKey, NULL_TTL_SECONDS, nullVal);
            }
            return null;
        });
    }

    private long nextJitteredTtlSeconds() {
        return BASE_TTL_SECONDS + ThreadLocalRandom.current().nextInt(JITTER_BOUND_SECONDS);
    }

    public record SlotMeta(
            Long slotId,
            Long venueId,
            LocalDate bookingDate,
            LocalTime startTime,
            String resourceType,
            String bookingMode) {
    }
}
