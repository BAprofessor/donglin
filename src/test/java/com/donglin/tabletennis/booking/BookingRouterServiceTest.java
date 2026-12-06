package com.donglin.tabletennis.booking;

import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.SlotMetaCacheService;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayParticipantMapper;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayRoomMapper;
import com.donglin.tabletennis.mq.MqConsumeService;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingRouterServiceTest {

    @Mock
    private PingpongTableSlotMapper slotMapper;
    @Mock
    private BookingOrderMapper orderMapper;
    @Mock
    private BookingOrderItemMapper orderItemMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private MatchPlayRoomMapper matchPlayRoomMapper;
    @Mock
    private MatchPlayParticipantMapper matchPlayParticipantMapper;
    @Mock
    private SlotBitmapService slotBitmapService;
    @Mock
    private SlotMetaCacheService slotMetaCacheService;
    @Mock
    private StockLuaService stockLuaService;
    @Mock
    private MqConsumeService mqConsumeService;
    @Mock
    private MqProducerService mqProducerService;
    @Mock
    private BookingCoreService mockCoreService;

    private BookingRouterService routerService;
    private BookingCoreService realCoreService;

    @BeforeEach
    void setUp() {
        routerService = new BookingRouterService(
                slotMetaCacheService, orderMapper, orderItemMapper, stockLuaService, mqProducerService, mockCoreService);
        realCoreService = new BookingCoreService(
                slotMapper, orderMapper, orderItemMapper, sysUserMapper,
                matchPlayRoomMapper, matchPlayParticipantMapper,
                new SnowflakeIdGenerator(1, 1), slotBitmapService, stockLuaService, mqConsumeService, mqProducerService);
    }

    @Test
    void normalSyncRouteSortsAndDeduplicatesSlotIds() {
        SlotMetaCacheService.SlotMeta s1 = meta(101L, 1L, PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_NORMAL_SYNC);
        SlotMetaCacheService.SlotMeta s2 = meta(102L, 1L, PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_NORMAL_SYNC);
        when(slotMetaCacheService.getSlotMetas(List.of(101L, 102L))).thenReturn(List.of(s1, s2));

        BookingOrder order = new BookingOrder();
        order.setId(9001L);
        order.setOrderNo("DL9001");
        order.setStatus(BookingOrder.STATUS_PENDING_PAYMENT);
        when(mockCoreService.createFullRentOrderInTx("req-1", 1001L, 1L, List.of(101L, 102L)))
                .thenReturn(order);

        BookingRouterService.BookingSubmitResult res =
                routerService.submitBooking(1001L, "req-1", 1L, List.of(102L, 101L, 102L));

        assertEquals(PingpongTableSlot.MODE_NORMAL_SYNC, res.bookingMode());
        assertEquals(BookingOrder.STATUS_PENDING_PAYMENT, res.status());
        assertEquals(9001L, res.orderId());
        verify(stockLuaService, never()).preDeduct(anyLong(), anyLong(), anyString(), anyList(), anyList());
    }

    @Test
    void hotAsyncRouteExecutesLuaPreDeductAndSendsMqWithoutDbQuery() {
        SlotMetaCacheService.SlotMeta hot = meta(201L, 1L, PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_HOT_ASYNC);
        SlotMetaCacheService.SlotMeta robot = meta(301L, 1L, PingpongTableSlot.RESOURCE_ROBOT, PingpongTableSlot.MODE_NORMAL_SYNC);
        when(slotMetaCacheService.getSlotMetas(List.of(201L, 301L))).thenReturn(List.of(hot, robot));
        when(stockLuaService.preDeduct(1L, 1001L, "req-hot-1", List.of(201L, 301L), List.of(301L))).thenReturn(1L);

        BookingRouterService.BookingSubmitResult res =
                routerService.submitBooking(1001L, "req-hot-1", 1L, List.of(301L, 201L));

        assertEquals(PingpongTableSlot.MODE_HOT_ASYNC, res.bookingMode());
        assertEquals("PROCESSING", res.status());
        verify(slotMapper, never()).selectOrderedByIds(anyList());
        verify(mqProducerService).sendHotBooking(argThat(m ->
                m.getRequestId().equals("req-hot-1")
                        && m.getSortedSlotIds().equals(List.of(201L, 301L))
                        && m.getRobotSlotIds().equals(List.of(301L))));
    }

    @Test
    void hotAsyncRejectsWhenRobotLimitExceededInLua() {
        SlotMetaCacheService.SlotMeta hotRobot = meta(302L, 1L, PingpongTableSlot.RESOURCE_ROBOT, PingpongTableSlot.MODE_HOT_ASYNC);
        when(slotMetaCacheService.getSlotMetas(List.of(302L))).thenReturn(List.of(hotRobot));
        when(stockLuaService.preDeduct(1L, 1001L, "req-robot-dup", List.of(302L), List.of(302L)))
                .thenReturn(-10001L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> routerService.submitBooking(1001L, "req-robot-dup", 1L, List.of(302L)));
        assertEquals(ErrorCode.ROBOT_LIMIT_EXCEEDED, ex.getErrorCode());
        verify(mqProducerService, never()).sendHotBooking(any());
    }

    @Test
    void hotAsyncCompensatesRedisWhenMqSendFails() {
        SlotMetaCacheService.SlotMeta hot = meta(201L, 1L, PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_HOT_ASYNC);
        when(slotMetaCacheService.getSlotMetas(List.of(201L))).thenReturn(List.of(hot));
        when(stockLuaService.preDeduct(1L, 1001L, "req-fail", List.of(201L), List.of())).thenReturn(1L);
        doThrow(new RuntimeException("broker down")).when(mqProducerService).sendHotBooking(any());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> routerService.submitBooking(1001L, "req-fail", 1L, List.of(201L)));
        assertEquals(ErrorCode.SYSTEM_ERROR, ex.getErrorCode());
        verify(stockLuaService).compensate(1L, 1001L, "req-fail", List.of(201L), List.of(), "FAILED", "排队人数过多，请稍后重试");
    }

    @Test
    void syncRobotDuplicateItemThrowsRobotLimitExceeded() {
        PingpongTableSlot robot = robotSlot(303L, 1L, PingpongTableSlot.MODE_NORMAL_SYNC, "15.00");
        when(slotMapper.selectOrderedByIds(List.of(303L))).thenReturn(List.of(robot));
        when(slotMapper.batchDeductStock(List.of(303L))).thenReturn(1);
        when(orderItemMapper.insert(any(BookingOrderItem.class)))
                .thenThrow(new DuplicateKeyException("uk_user_robot_slot_active"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> realCoreService.createFullRentOrderInTx("req-sync-robot-dup", 1001L, 1L, List.of(303L)));
        assertEquals(ErrorCode.ROBOT_LIMIT_EXCEEDED, ex.getErrorCode());
    }

    @Test
    void syncRobotOrderMarksRedisLimitAfterCommitAndCancelReleasesIt() {
        PingpongTableSlot robot = robotSlot(304L, 1L, PingpongTableSlot.MODE_NORMAL_SYNC, "15.00");
        when(slotMapper.selectOrderedByIds(List.of(304L))).thenReturn(List.of(robot));
        when(slotMapper.batchDeductStock(List.of(304L))).thenReturn(1);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mqProducerService).runAfterCommit(any());

        BookingOrder created = realCoreService.createFullRentOrderInTx("req-sync-robot-ok", 1001L, 1L, List.of(304L));
        verify(stockLuaService).markRobotLimitOwned(1L, 1001L, "req-sync-robot-ok", List.of(304L));

        BookingOrderItem lockedItem = new BookingOrderItem();
        lockedItem.setOrderId(created.getId());
        lockedItem.setUserId(1001L);
        lockedItem.setSlotId(304L);
        lockedItem.setRobotLimitSlotId(304L);
        lockedItem.setItemStatus(BookingOrderItem.ITEM_LOCKED);

        when(orderMapper.selectById(created.getId())).thenReturn(created);
        when(orderItemMapper.selectList(any())).thenReturn(List.of(lockedItem));
        when(orderMapper.updateStatusWithVersion(created.getId(), BookingOrder.STATUS_PENDING_PAYMENT,
                BookingOrder.STATUS_USER_CANCELLED, 0)).thenReturn(1);

        realCoreService.cancelOrder(created.getId(), 1001L);
        verify(orderItemMapper).releaseItemsByOrderId(created.getId());
        verify(stockLuaService).releaseRobotLimitIfOwned(1L, 1001L, "req-sync-robot-ok", List.of(304L));
    }

    @Test
    void partialBatchDeductThrowsInsufficientAndAvoidsPartialLock() {
        PingpongTableSlot s1 = slot(101L, 1L, PingpongTableSlot.MODE_NORMAL_SYNC, "25.00");
        PingpongTableSlot s2 = slot(102L, 1L, PingpongTableSlot.MODE_NORMAL_SYNC, "25.00");
        when(slotMapper.selectOrderedByIds(List.of(101L, 102L))).thenReturn(List.of(s1, s2));
        // 模拟2个时段中只抢到1个
        when(slotMapper.batchDeductStock(List.of(101L, 102L))).thenReturn(1);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> realCoreService.createFullRentOrderInTx("req-partial", 1001L, 1L, List.of(102L, 101L)));
        assertEquals(ErrorCode.SLOT_STOCK_INSUFFICIENT, ex.getErrorCode());
        verify(orderMapper, never()).insert(any(BookingOrder.class));
    }

    @Test
    void syncBookingRejectsPastSlot() {
        SlotMetaCacheService.SlotMeta pastSlot = new SlotMetaCacheService.SlotMeta(
                105L, 1L, LocalDate.now().minusDays(1), LocalTime.of(19, 0),
                PingpongTableSlot.RESOURCE_TABLE, PingpongTableSlot.MODE_NORMAL_SYNC);
        when(slotMetaCacheService.getSlotMetas(List.of(105L))).thenReturn(List.of(pastSlot));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> routerService.submitBooking(1001L, "req-past", 1L, List.of(105L)));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        verify(mockCoreService, never()).createFullRentOrderInTx(anyString(), anyLong(), anyLong(), anyList());
    }

    private SlotMetaCacheService.SlotMeta meta(Long id, Long venueId, String resourceType, String mode) {
        return new SlotMetaCacheService.SlotMeta(
                id, venueId, LocalDate.now().plusDays(1), LocalTime.of(19, 0), resourceType, mode);
    }

    private PingpongTableSlot slot(Long id, Long venueId, String mode, String price) {
        PingpongTableSlot s = new PingpongTableSlot();
        s.setId(id);
        s.setVenueId(venueId);
        s.setTableId(1L);
        s.setResourceType(PingpongTableSlot.RESOURCE_TABLE);
        s.setBookingDate(LocalDate.now().plusDays(1));
        s.setSlotIndex(22);
        s.setStartTime(LocalTime.of(19, 0));
        s.setEndTime(LocalTime.of(19, 30));
        s.setBookingMode(mode);
        s.setPrice(new BigDecimal(price));
        s.setAvailableStock(1);
        s.setStatus(PingpongTableSlot.STATUS_AVAILABLE);
        return s;
    }

    private PingpongTableSlot robotSlot(Long id, Long venueId, String mode, String price) {
        PingpongTableSlot s = slot(id, venueId, mode, price);
        s.setTableId(100L);
        s.setResourceType(PingpongTableSlot.RESOURCE_ROBOT);
        s.setAvailableStock(3);
        return s;
    }
}
