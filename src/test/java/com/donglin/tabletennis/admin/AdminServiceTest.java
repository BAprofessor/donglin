package com.donglin.tabletennis.admin;

import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.SlotMetaCacheService;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.cache.VenueCacheService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayRoomMapper;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @Mock
    private BookingOrderMapper orderMapper;
    @Mock
    private BookingOrderItemMapper orderItemMapper;
    @Mock
    private PingpongTableMapper tableMapper;
    @Mock
    private PingpongTableSlotMapper slotMapper;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private WaitlistOrderMapper waitlistMapper;
    @Mock
    private MatchPlayRoomMapper roomMapper;
    @Mock
    private VenueCacheService venueCacheService;
    @Mock
    private SlotMetaCacheService slotMetaCacheService;
    @Mock
    private SlotBitmapService slotBitmapService;
    @Mock
    private StockLuaService stockLuaService;
    @Mock
    private MqProducerService mqProducerService;

    private AdminService adminService;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(
                orderMapper, orderItemMapper, tableMapper, slotMapper, userMapper,
                waitlistMapper, roomMapper, venueCacheService, slotMetaCacheService, slotBitmapService,
                stockLuaService, mqProducerService);
    }

    @Test
    void updateTableEvictsVenueCache() {
        PingpongTable table = new PingpongTable();
        table.setId(1L);
        table.setVenueId(1L);
        table.setTableName("1号台");
        table.setTableType(PingpongTable.TYPE_VIP_RAINBOW);
        table.setBaseSlotPrice(new BigDecimal("40.00"));
        table.setTotalStock(1);
        table.setStatus(PingpongTable.STATUS_ACTIVE);
        when(tableMapper.selectById(1L)).thenReturn(table);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mqProducerService).runAfterCommit(any());

        adminService.updateTable(1L, "1号彩虹VIP", null, new BigDecimal("45.00"), null, PingpongTable.STATUS_MAINTENANCE);

        assertEquals("1号彩虹VIP", table.getTableName());
        assertEquals(PingpongTable.STATUS_MAINTENANCE, table.getStatus());
        verify(venueCacheService).evictVenueDetail(1L);
    }

    @Test
    void updateSlotOfflineSyncsRedisAndBitmap() {
        PingpongTableSlot slot = new PingpongTableSlot();
        slot.setId(500L);
        slot.setVenueId(1L);
        slot.setTableId(1L);
        slot.setResourceType(PingpongTableSlot.RESOURCE_TABLE);
        slot.setBookingDate(LocalDate.now().plusDays(1));
        slot.setSlotIndex(20);
        slot.setTotalStock(1);
        slot.setAvailableStock(1);
        slot.setStatus(PingpongTableSlot.STATUS_AVAILABLE);
        slot.setBookingMode(PingpongTableSlot.MODE_NORMAL_SYNC);

        when(slotMapper.selectById(500L)).thenReturn(slot);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mqProducerService).runAfterCommit(any());

        PingpongTableSlot updated = adminService.updateSlot(500L, PingpongTableSlot.MODE_HOT_ASYNC, PingpongTableSlot.STATUS_OFFLINE);

        assertEquals(PingpongTableSlot.STATUS_OFFLINE, updated.getStatus());
        assertEquals(0, updated.getAvailableStock());
        verify(stockLuaService).syncSlotStock(1L, 500L, 0);
        verify(slotMetaCacheService).cacheSlot(updated);
        verify(slotBitmapService).setSlotOccupied(1L, slot.getBookingDate(), 1L, 20, true);
    }

    @Test
    void adminCannotDisableSelf() {
        SysUser admin = new SysUser();
        admin.setId(1000L);
        admin.setStatus(SysUser.STATUS_ACTIVE);
        admin.setRole(SysUser.ROLE_ADMIN);
        when(userMapper.selectById(1000L)).thenReturn(admin);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> adminService.updateUser(1000L, 1000L, SysUser.STATUS_DISABLED, null, null));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
    }

    @Test
    void deleteUserRejectsAdminOrSelf() {
        SysUser admin = new SysUser();
        admin.setId(1000L);
        admin.setRole(SysUser.ROLE_ADMIN);
        when(userMapper.selectById(1000L)).thenReturn(admin);

        BusinessException selfEx = assertThrows(BusinessException.class,
                () -> adminService.deleteUser(1000L, 1000L));
        assertEquals(ErrorCode.PARAM_INVALID, selfEx.getErrorCode());

        BusinessException adminEx = assertThrows(BusinessException.class,
                () -> adminService.deleteUser(1000L, 9999L));
        assertEquals(ErrorCode.PARAM_INVALID, adminEx.getErrorCode());
    }

    @Test
    void deleteUserRejectsActiveOrder() {
        SysUser player = new SysUser();
        player.setId(1001L);
        player.setRole(SysUser.ROLE_USER);
        when(userMapper.selectById(1001L)).thenReturn(player);
        when(orderMapper.selectCount(any())).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> adminService.deleteUser(1001L, 1000L));
        assertEquals(ErrorCode.ORDER_STATE_INVALID, ex.getErrorCode());
    }

    @Test
    void deleteUserSucceedsWhenNoActiveOrdersOrWaitlists() {
        SysUser player = new SysUser();
        player.setId(1006L);
        player.setRole(SysUser.ROLE_USER);
        when(userMapper.selectById(1006L)).thenReturn(player);
        when(orderMapper.selectCount(any())).thenReturn(0L);
        when(waitlistMapper.selectCount(any())).thenReturn(0L);

        adminService.deleteUser(1006L, 1000L);

        verify(userMapper).deleteById(1006L);
    }
}
