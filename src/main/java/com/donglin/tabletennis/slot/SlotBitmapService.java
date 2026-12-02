package com.donglin.tabletennis.slot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 球台时间轴 BitMap 管理与 Redis Pipeline 批量位图读取服务。
 *
 * @author donglin
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlotBitmapService {

    private static final long EXPIRE_AFTER_DAY_END_HOURS = 24L;

    private static final BitFieldSubCommands GET_U28_SUB_COMMAND = BitFieldSubCommands.create()
            .get(BitFieldSubCommands.BitFieldType.unsigned(SlotBitmapMath.TOTAL_SLOTS_PER_DAY))
            .valueAt(0);

    private final StringRedisTemplate stringRedisTemplate;
    private final PingpongTableMapper pingpongTableMapper;
    private final PingpongTableSlotMapper slotMapper;

    /**
     * 更新单个槽位在 BitMap 中的占用标记（1=占用/锁定，0=空闲）。
 *
 * @author donglin
     */
    public void setSlotOccupied(long venueId, LocalDate date, long tableId, int slotIndex, boolean occupied) {
        String key = RedisKeyConstants.bitmapTableKey(venueId, date, tableId);
        stringRedisTemplate.opsForValue().setBit(key, slotIndex, occupied);
        stringRedisTemplate.expireAt(key, expireInstantForDate(date));
    }

    /**
     * 批量更新多个槽位在 BitMap 中的占用标记。
 *
 * @author donglin
     */
    public void setSlotsOccupied(List<PingpongTableSlot> slots, boolean occupied) {
        if (slots == null || slots.isEmpty()) {
            return;
        }
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PingpongTableSlot slot : slots) {
                if (!PingpongTableSlot.RESOURCE_TABLE.equals(slot.getResourceType())) {
                    continue;
                }
                String key = RedisKeyConstants.bitmapTableKey(slot.getVenueId(), slot.getBookingDate(), slot.getTableId());
                byte[] rawKey = key.getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().setBit(rawKey, slot.getSlotIndex(), occupied);
                connection.keyCommands().expireAt(rawKey, expireInstantForDate(slot.getBookingDate()).getEpochSecond());
            }
            return null;
        });
    }

    /**
     * 通过 Redis Pipeline 一次性拉取多张球台全天 28 个槽位的状态字（低位优先 int）。
 *
 * @author donglin
     */
    public Map<Long, Integer> getTableStates(long venueId, LocalDate date, List<Long> tableIds) {
        if (tableIds.isEmpty()) {
            return HashMap.newHashMap(0);
        }
        Map<Long, Integer> result = HashMap.newHashMap(tableIds.size());
        List<Object> pipelineResults = stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (Long tableId : tableIds) {
                byte[] rawKey = RedisKeyConstants.bitmapTableKey(venueId, date, tableId)
                        .getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().bitField(rawKey, GET_U28_SUB_COMMAND);
            }
            return null;
        });

        for (int i = 0; i < tableIds.size(); i++) {
            Long tableId = tableIds.get(i);
            Object rawObj = i < pipelineResults.size() ? pipelineResults.get(i) : null;
            long rawU28 = 0L;
            if (rawObj instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Number num) {
                rawU28 = num.longValue();
            }
            result.put(tableId, SlotBitmapMath.fromRedisU28(rawU28));
        }
        return result;
    }

    /**
     * 基于 MySQL 实际状态全量重建/校准指定球馆某天的球台 BitMap。
 *
 * @author donglin
     */
    public int rebuildVenueDateBitmaps(long venueId, LocalDate date) {
        List<PingpongTable> tables = pingpongTableMapper.selectList(
                new LambdaQueryWrapper<PingpongTable>()
                        .eq(PingpongTable::getVenueId, venueId)
                        .ne(PingpongTable::getTableType, PingpongTable.TYPE_ROBOT));
        if (tables.isEmpty()) {
            return 0;
        }

        List<PingpongTableSlot> slots = slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, venueId)
                        .eq(PingpongTableSlot::getBookingDate, date)
                        .eq(PingpongTableSlot::getResourceType, PingpongTableSlot.RESOURCE_TABLE));
        if (slots.isEmpty()) {
            return 0;
        }

        Map<Long, List<PingpongTableSlot>> slotsByTable = HashMap.newHashMap(tables.size());
        for (PingpongTableSlot slot : slots) {
            slotsByTable.computeIfAbsent(slot.getTableId(), k -> new java.util.ArrayList<>()).add(slot);
        }

        long expireEpoch = expireInstantForDate(date).getEpochSecond();
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PingpongTable table : tables) {
                List<PingpongTableSlot> tableSlots = slotsByTable.get(table.getId());
                if (tableSlots == null || tableSlots.isEmpty()) {
                    continue;
                }
                String key = RedisKeyConstants.bitmapTableKey(venueId, date, table.getId());
                byte[] rawKey = key.getBytes(StandardCharsets.UTF_8);
                for (PingpongTableSlot slot : tableSlots) {
                    boolean occupied = !PingpongTableSlot.STATUS_AVAILABLE.equals(slot.getStatus())
                            || slot.getAvailableStock() == null
                            || slot.getAvailableStock() <= 0;
                    connection.stringCommands().setBit(rawKey, slot.getSlotIndex(), occupied);
                }
                connection.keyCommands().expireAt(rawKey, expireEpoch);
            }
            return null;
        });
        return tables.size();
    }

    private java.time.Instant expireInstantForDate(LocalDate date) {
        // 场次日期结束后 +24 小时过期
        LocalDateTime expireAt = LocalDateTime.of(date.plusDays(1), LocalTime.MIDNIGHT)
                .plus(Duration.ofHours(EXPIRE_AFTER_DAY_END_HOURS));
        return expireAt.atZone(ZoneId.systemDefault()).toInstant();
    }
}
