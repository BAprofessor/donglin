package com.donglin.tabletennis.slot;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlotBitmapMathTest {

    @Test
    void timeToSlotIndexMapping() {
        assertEquals(0, SlotBitmapMath.startTimeToSlotIndex(LocalTime.of(8, 0)));
        assertEquals(22, SlotBitmapMath.startTimeToSlotIndex(LocalTime.of(19, 0)));
        assertEquals(27, SlotBitmapMath.startTimeToSlotIndex(LocalTime.of(21, 30)));
        assertEquals(26, SlotBitmapMath.endTimeToSlotIndexExclusive(LocalTime.of(21, 0)));
        assertEquals(28, SlotBitmapMath.endTimeToSlotIndexExclusive(LocalTime.of(22, 0)));
        assertEquals(LocalTime.of(19, 0), SlotBitmapMath.slotIndexToStartTime(22));
        assertEquals(LocalTime.of(21, 0), SlotBitmapMath.slotIndexToEndTime(25));
    }

    @Test
    void fromRedisU28BitOrderConversion() {
        // Redis offset=0 是 u28 最高位(bit 27)，offset=22 对应 bit (27 - 22 = 5)，offset=27 对应 bit 0
        long rawU28 = (1L << 27) | (1L << 5) | 1L;
        int state = SlotBitmapMath.fromRedisU28(rawU28);

        assertEquals(1, (state >>> 0) & 1);
        assertEquals(1, (state >>> 22) & 1);
        assertEquals(1, (state >>> 27) & 1);
        assertEquals(0, (state >>> 23) & 1);
    }

    @Test
    void exactRangeMaskMatchesDocumentExample() {
        // 19:00-21:00 对应 slot 22, 23, 24, 25
        int mask = SlotBitmapMath.buildRangeMask(22, 4);
        assertEquals(0b1111 << 22, mask);

        // 边界槽 21 和 26 被占用时，19:00-21:00 仍判定空闲
        int boundaryOccupied = (1 << 21) | (1 << 26);
        assertTrue(SlotBitmapMath.isRangeFree(boundaryOccupied, 22, 4));

        // 中间槽 23 被占用时，判定不可用
        int middleOccupied = boundaryOccupied | (1 << 23);
        assertFalse(SlotBitmapMath.isRangeFree(middleOccupied, 22, 4));
    }

    @Test
    void slidingWindowFindsAllConsecutiveFreeStarts() {
        // 18:00-22:00 为 slot 20..27 (endExclusive=28)
        // 仅 slot 21 被占用，则在 [20, 28) 找连续 4 槽(2小时)，只能从 22, 23, 24 开始
        int state = (1 << 21);
        List<Integer> starts = SlotBitmapMath.findConsecutiveFreeStarts(state, 20, 28, 4);
        assertEquals(List.of(22, 23, 24), starts);
    }
}
