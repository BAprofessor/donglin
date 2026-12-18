package com.donglin.tabletennis.slot;

import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 球台全天 28 个半小时时间槽（08:00-22:00）的 BitMap 位运算核心工具类。
 * bit i (0..27) 为 0 表示空闲，1 表示已占用。
 */
public final class SlotBitmapMath {

    public static final LocalTime OPEN_TIME = LocalTime.of(8, 0);
    public static final LocalTime CLOSE_TIME = LocalTime.of(22, 0);
    public static final int SLOT_MINUTES = 30;
    public static final int TOTAL_SLOTS_PER_DAY = 28;

    private SlotBitmapMath() {}

    public static int startTimeToSlotIndex(LocalTime startTime) {
        if (startTime == null || startTime.isBefore(OPEN_TIME) || !startTime.isBefore(CLOSE_TIME)) {
            throw new IllegalArgumentException("开始时间必须在 08:00 到 21:30 之间: " + startTime);
        }
        return toAlignedSlotIndex(startTime);
    }

    public static int endTimeToSlotIndexExclusive(LocalTime endTime) {
        if (endTime == null || !endTime.isAfter(OPEN_TIME) || endTime.isAfter(CLOSE_TIME)) {
            throw new IllegalArgumentException("结束时间必须在 08:30 到 22:00 之间: " + endTime);
        }
        return toAlignedSlotIndex(endTime);
    }

    private static int toAlignedSlotIndex(LocalTime time) {
        long minutes = Duration.between(OPEN_TIME, time).toMinutes();
        if (minutes % SLOT_MINUTES != 0) {
            throw new IllegalArgumentException("时间必须为半小时整点对齐: " + time);
        }
        return (int) (minutes / SLOT_MINUTES);
    }

    public static LocalTime slotIndexToStartTime(int slotIndex) {
        validateSlotIndex(slotIndex);
        return OPEN_TIME.plusMinutes((long) slotIndex * SLOT_MINUTES);
    }

    public static LocalTime slotIndexToEndTime(int slotIndex) {
        validateSlotIndex(slotIndex);
        return OPEN_TIME.plusMinutes((long) (slotIndex + 1) * SLOT_MINUTES);
    }

    public static int fromRedisU28(long rawU28) {
        int state = 0;
        for (int i = 0; i < TOTAL_SLOTS_PER_DAY; i++) {
            if (((rawU28 >>> (TOTAL_SLOTS_PER_DAY - 1 - i)) & 1L) != 0L) {
                state |= (1 << i);
            }
        }
        return state;
    }

    public static int buildRangeMask(int startSlot, int slotCount) {
        if (startSlot < 0 || slotCount <= 0 || startSlot + slotCount > TOTAL_SLOTS_PER_DAY) {
            throw new IllegalArgumentException("无效槽位区间: start=" + startSlot + ", count=" + slotCount);
        }
        return ((1 << slotCount) - 1) << startSlot;
    }

    public static boolean isRangeFree(int state, int startSlot, int slotCount) {
        return (state & buildRangeMask(startSlot, slotCount)) == 0;
    }

    public static List<Integer> findConsecutiveFreeStarts(
            int state, int windowStart, int windowEndExclusive, int requiredSlots) {
        if (windowStart < 0 || windowEndExclusive > TOTAL_SLOTS_PER_DAY
                || requiredSlots <= 0 || windowStart + requiredSlots > windowEndExclusive) {
            throw new IllegalArgumentException(
                    "无效窗口参数: [" + windowStart + "," + windowEndExclusive + "), required=" + requiredSlots);
        }
        int lastStart = windowEndExclusive - requiredSlots;
        List<Integer> results = new ArrayList<>(lastStart - windowStart + 1);
        int mask = buildRangeMask(windowStart, requiredSlots);
        for (int start = windowStart; start <= lastStart; start++) {
            if ((state & mask) == 0) {
                results.add(start);
            }
            mask <<= 1;
        }
        return results;
    }

    private static void validateSlotIndex(int slotIndex) {
        if (slotIndex < 0 || slotIndex >= TOTAL_SLOTS_PER_DAY) {
            throw new IllegalArgumentException("slotIndex 超出 0~27 范围: " + slotIndex);
        }
    }
}
