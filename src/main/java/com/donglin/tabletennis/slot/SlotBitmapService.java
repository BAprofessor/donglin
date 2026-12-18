package com.donglin.tabletennis.slot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 球台时间轴 BitMap 管理与 Redis Pipeline 批量位图读取服务。
 */
@Service
@RequiredArgsConstructor
public class SlotBitmapService {

    private static final BitFieldSubCommands GET_U28_SUB_COMMAND = BitFieldSubCommands.create()
            .get(BitFieldSubCommands.BitFieldType.unsigned(SlotBitmapMath.TOTAL_SLOTS_PER_DAY))
            .valueAt(0);

    private final StringRedisTemplate stringRedisTemplate;
    private final PingpongTableMapper pingpongTableMapper;
    private final PingpongTableSlotMapper slotMapper;

    public void setSlotOccupied(long venueId, LocalDate date, long tableId, int slotIndex, boolean occupied) {
        String key = RedisKeyConstants.bitmapTableKey(venueId, date, tableId);
        stringRedisTemplate.opsForValue().setBit(key, slotIndex, occupied);
        stringRedisTemplate.expireAt(key, expireInstantForDate(date));
    }

    public void setSlotsOccupied(List<PingpongTableSlot> slots, boolean occupied) {
        if (slots == null || slots.isEmpty()) {
            return;
        }
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PingpongTableSlot slot : slots) {
                if (!PingpongTableSlot.RESOURCE_TABLE.equals(slot.getResourceType())) {
                    continue;
                }
                byte[] rawKey = RedisKeyConstants.bitmapTableKey(
                        slot.getVenueId(), slot.getBookingDate(), slot.getTableId()).getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().setBit(rawKey, slot.getSlotIndex(), occupied);
                connection.keyCommands().expireAt(rawKey, expireInstantForDate(slot.getBookingDate()).getEpochSecond());
            }
            return null;
        });
    }

    public Map<Long, Integer> getTableStates(long venueId, LocalDate date, List<Long> tableIds) {
        if (tableIds.isEmpty()) {
            return HashMap.newHashMap(0);
        }
        List<Object> pipelineResults = stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (Long tableId : tableIds) {
                byte[] rawKey = RedisKeyConstants.bitmapTableKey(venueId, date, tableId).getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().bitField(rawKey, GET_U28_SUB_COMMAND);
            }
            return null;
        });
        Map<Long, Integer> result = HashMap.newHashMap(tableIds.size());
        for (int i = 0; i < tableIds.size(); i++) {
            Object rawObj = i < pipelineResults.size() ? pipelineResults.get(i) : null;
            long rawU28 = (rawObj instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Number num)
                    ? num.longValue() : 0L;
            result.put(tableIds.get(i), SlotBitmapMath.fromRedisU28(rawU28));
        }
        return result;
    }

    public int rebuildVenueDateBitmaps(long venueId, LocalDate date) {
        List<PingpongTable> tables = pingpongTableMapper.selectList(new LambdaQueryWrapper<PingpongTable>()
                .eq(PingpongTable::getVenueId, venueId).ne(PingpongTable::getTableType, PingpongTable.TYPE_ROBOT));
        if (tables.isEmpty()) {
            return 0;
        }
        List<PingpongTableSlot> slots = slotMapper.selectList(new LambdaQueryWrapper<PingpongTableSlot>()
                .eq(PingpongTableSlot::getVenueId, venueId)
                .eq(PingpongTableSlot::getBookingDate, date)
                .eq(PingpongTableSlot::getResourceType, PingpongTableSlot.RESOURCE_TABLE));
        if (slots.isEmpty()) {
            return 0;
        }

        Map<Long, List<PingpongTableSlot>> slotsByTable = slots.stream()
                .collect(Collectors.groupingBy(PingpongTableSlot::getTableId));
        long expireEpoch = expireInstantForDate(date).getEpochSecond();
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PingpongTable table : tables) {
                List<PingpongTableSlot> tableSlots = slotsByTable.get(table.getId());
                if (tableSlots == null || tableSlots.isEmpty()) {
                    continue;
                }
                byte[] rawKey = RedisKeyConstants.bitmapTableKey(venueId, date, table.getId()).getBytes(StandardCharsets.UTF_8);
                for (PingpongTableSlot slot : tableSlots) {
                    boolean occupied = !PingpongTableSlot.STATUS_AVAILABLE.equals(slot.getStatus())
                            || slot.getAvailableStock() == null || slot.getAvailableStock() <= 0;
                    connection.stringCommands().setBit(rawKey, slot.getSlotIndex(), occupied);
                }
                connection.keyCommands().expireAt(rawKey, expireEpoch);
            }
            return null;
        });
        return tables.size();
    }

    private static Instant expireInstantForDate(LocalDate date) {
        return date.plusDays(2).atTime(LocalTime.MIDNIGHT).atZone(ZoneId.systemDefault()).toInstant();
    }
}
