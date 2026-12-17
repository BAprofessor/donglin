package com.donglin.tabletennis.slot;

import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.cache.SlotMetaCacheService;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SlotServiceTest {

    @Mock
    private VenueMapper venueMapper;
    @Mock
    private PingpongTableMapper pingpongTableMapper;
    @Mock
    private PingpongTableSlotMapper slotMapper;
    @Mock
    private BookingOrderItemMapper orderItemMapper;
    @Mock
    private WaitlistOrderMapper waitlistOrderMapper;
    @Mock
    private SlotBitmapService slotBitmapService;
    @Mock
    private SlotMetaCacheService slotMetaCacheService;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private MqProducerService mqProducerService;

    private SlotService slotService;

    @BeforeEach
    void setUp() {
        slotService = new SlotService(
                venueMapper, pingpongTableMapper, slotMapper, orderItemMapper, waitlistOrderMapper,
                slotBitmapService, slotMetaCacheService, new SnowflakeIdGenerator(1, 1),
                stringRedisTemplate, mqProducerService);
    }

    @Test
    void getVenueSlotGridMarksBookedAndWaitlistedSlotsForCurrentUser() {
        LocalDate date = LocalDate.now().plusDays(1);
        PingpongTable table = new PingpongTable();
        table.setId(1L);
        table.setVenueId(1L);
        table.setTableNo("01");
        table.setTableName("1号台");
        table.setTableType(PingpongTable.TYPE_VIP_RAINBOW);
        table.setTotalStock(1);

        PingpongTableSlot mineSlot = slot(101L, 1L, date, 20, 0);
        PingpongTableSlot waitSlot = slot(102L, 1L, date, 21, 0);
        PingpongTableSlot freeSlot = slot(103L, 1L, date, 22, 1);

        WaitlistOrder wl = new WaitlistOrder();
        wl.setSlotId(102L);
        wl.setUserId(1001L);
        wl.setStatus(WaitlistOrder.STATUS_WAITING);

        when(pingpongTableMapper.selectList(any())).thenReturn(List.of(table));
        when(slotMapper.selectList(any())).thenReturn(List.of(mineSlot, waitSlot, freeSlot));
        when(orderItemMapper.findActiveSlotIdsByUserAndVenueDate(1001L, 1L, date)).thenReturn(List.of(101L));
        when(waitlistOrderMapper.selectList(any())).thenReturn(List.of(wl));
        when(slotBitmapService.getTableStates(1L, date, List.of(1L))).thenReturn(Map.of(1L, 0));

        SlotService.VenueSlotGridVO grid = slotService.getVenueSlotGrid(1L, date, 1001L);
        List<SlotService.SlotCellVO> cells = grid.tables().get(0).slots();

        assertTrue(cells.get(0).bookedByMe());
        assertFalse(cells.get(0).waitlistedByMe());
        assertFalse(cells.get(1).bookedByMe());
        assertTrue(cells.get(1).waitlistedByMe());
        assertFalse(cells.get(2).bookedByMe());
        assertFalse(cells.get(2).waitlistedByMe());
    }

    @Test
    void getVenueSlotGridSkipsOwnershipQueriesWhenAnonymous() {
        LocalDate date = LocalDate.now().plusDays(1);
        PingpongTable table = new PingpongTable();
        table.setId(1L);
        table.setVenueId(1L);
        table.setTableNo("01");
        table.setTableName("1号台");
        table.setTableType(PingpongTable.TYPE_VIP_RAINBOW);
        table.setTotalStock(1);
        PingpongTableSlot freeSlot = slot(103L, 1L, date, 22, 1);

        when(pingpongTableMapper.selectList(any())).thenReturn(List.of(table));
        when(slotMapper.selectList(any())).thenReturn(List.of(freeSlot));
        when(slotBitmapService.getTableStates(1L, date, List.of(1L))).thenReturn(Map.of(1L, 0));

        SlotService.VenueSlotGridVO grid = slotService.getVenueSlotGrid(1L, date, null);
        SlotService.SlotCellVO cell = grid.tables().get(0).slots().get(0);

        assertFalse(cell.bookedByMe());
        assertFalse(cell.waitlistedByMe());
        verifyNoInteractions(orderItemMapper, waitlistOrderMapper);
    }

    private PingpongTableSlot slot(Long id, Long tableId, LocalDate date, int idx, int stock) {
        PingpongTableSlot s = new PingpongTableSlot();
        s.setId(id);
        s.setVenueId(1L);
        s.setTableId(tableId);
        s.setResourceType(PingpongTableSlot.RESOURCE_TABLE);
        s.setBookingDate(date);
        s.setSlotIndex(idx);
        s.setStartTime(LocalTime.of(18, 0));
        s.setEndTime(LocalTime.of(18, 30));
        s.setPrice(new BigDecimal("40.00"));
        s.setBookingMode(PingpongTableSlot.MODE_HOT_ASYNC);
        s.setTotalStock(1);
        s.setAvailableStock(stock);
        s.setStatus(stock > 0 ? PingpongTableSlot.STATUS_AVAILABLE : PingpongTableSlot.STATUS_LOCKED);
        return s;
    }
}
