package com.donglin.tabletennis.slot;

import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 球台全天 28 个半小时时间槽（08:00-22:00）的 BitMap 位运算核心工具类。
 * <p>
 * 约定：位图 bit i (0 <= i <= 27) 为 0 表示空闲，1 表示已占用/锁定。
 * Redis BITFIELD ... GET u28 0 返回大端无符号 28 位整数，需通过 {@link #fromRedisU28(long)}
 * 转为低位优先的 int 状态字，使得 (state >>> slotIndex) & 1 与 slotIndex 严格一一对应。
 *
 * @author donglin
 */
public final class SlotBitmapMath {

    public static final LocalTime OPEN_TIME = LocalTime.of(8, 0);
    public static final LocalTime CLOSE_TIME = LocalTime.of(22, 0);
    public static final int SLOT_MINUTES = 30;
    public static final int TOTAL_SLOTS_PER_DAY = 28;

    private SlotBitmapMath() {
    }

    /**
     * 将开始时间转换为半小时槽位下标（0..27）。
 *
 * @author donglin
     */
    public static int startTimeToSlotIndex(LocalTime startTime) {
        if (startTime == null || startTime.isBefore(OPEN_TIME) || !startTime.isBefore(CLOSE_TIME)) {
            throw new IllegalArgumentException("开始时间必须在 08:00 到 21:30 之间: " + startTime);
        }
        long minutes = Duration.between(OPEN_TIME, startTime).toMinutes();
        if (minutes % SLOT_MINUTES != 0) {
            throw new IllegalArgumentException("时间必须为半小时整点对齐: " + startTime);
        }
        return (int) (minutes / SLOT_MINUTES);
    }

    /**
     * 将结束时间转换为开区间右边界槽位下标（1..28）。
 *
 * @author donglin
     */
    public static int endTimeToSlotIndexExclusive(LocalTime endTime) {
        if (endTime == null || !endTime.isAfter(OPEN_TIME) || endTime.isAfter(CLOSE_TIME)) {
            throw new IllegalArgumentException("结束时间必须在 08:30 到 22:00 之间: " + endTime);
        }
        long minutes = Duration.between(OPEN_TIME, endTime).toMinutes();
        if (minutes % SLOT_MINUTES != 0) {
            throw new IllegalArgumentException("时间必须为半小时整点对齐: " + endTime);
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

    /**
     * 将 Redis `BITFIELD key GET u28 0` 返回的大端 u28 整数转为 Java 低位对齐的 28 位状态字。
     * Redis 中 offset=0 位于 u28 的最高位（bit 27），offset=27 位于最低位（bit 0）。
 *
 * @author donglin
     */
    public static int fromRedisU28(long rawU28) {
        int state = 0;
        for (int slotIndex = 0; slotIndex < TOTAL_SLOTS_PER_DAY; slotIndex++) {
            int redisBitPos = TOTAL_SLOTS_PER_DAY - 1 - slotIndex;
            if (((rawU28 >>> redisBitPos) & 1L) != 0L) {
                state |= (1 << slotIndex);
            }
        }
        return state;
    }

    /**
     * 构造从 startSlot 开始连续 slotCount 位的掩码。
 *
 * @author donglin
     */
    public static int buildRangeMask(int startSlot, int slotCount) {
        if (startSlot < 0 || slotCount <= 0 || startSlot + slotCount > TOTAL_SLOTS_PER_DAY) {
            throw new IllegalArgumentException("无效槽位区间: start=" + startSlot + ", count=" + slotCount);
        }
        int baseMask = (slotCount == 32) ? -1 : ((1 << slotCount) - 1);
        return baseMask << startSlot;
    }

    /**
     * 判断 [startSlot, startSlot + slotCount) 连续时段是否全部空闲。
 *
 * @author donglin
     */
    public static boolean isRangeFree(int state, int startSlot, int slotCount) {
        int mask = buildRangeMask(startSlot, slotCount);
        return (state & mask) == 0;
    }

    /**
     * 滑动窗口位运算检索：在 [windowStart, windowEndExclusive) 内找出所有连续 requiredSlots 个半小时空闲的起始槽位。
 *
 * @author donglin
     */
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
