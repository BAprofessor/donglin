package com.donglin.tabletennis.waitlist;

import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.mq.MqConsumeService;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.mq.SlotReleaseReason;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.mq.mapper.MqConsumeRecordMapper;
import com.donglin.tabletennis.mq.message.SlotReleasedMessage;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WaitlistServiceTest {

    @Mock
    private PingpongTableSlotMapper slotMapper;
    @Mock
    private BookingOrderItemMapper orderItemMapper;
    @Mock
    private WaitlistOrderMapper waitlistOrderMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private StockLuaService stockLuaService;
    @Mock
    private SlotBitmapService slotBitmapService;
    @Mock
    private BookingCoreService bookingCoreService;
    @Mock
    private MqConsumeService mqConsumeService;
    @Mock
    private MqConsumeRecordMapper consumeRecordMapper;
    @Mock
    private MqProducerService mqProducerService;
    @Mock
    private TransactionTemplate transactionTemplate;

    private WaitlistService waitlistService;

    @BeforeEach
    void setUp() {
        lenient().when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> callback = inv.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        waitlistService = new WaitlistService(
                slotMapper, orderItemMapper, waitlistOrderMapper, sysUserMapper, new SnowflakeIdGenerator(1, 1),
                stringRedisTemplate, stockLuaService, slotBitmapService, bookingCoreService,
                mqConsumeService, consumeRecordMapper, mqProducerService, transactionTemplate);
    }

    @Test
    void joinWaitlistRejectsWhenUserAlreadyHoldsSlot() {
        PingpongTableSlot slot = tableSlot(201L);
        slot.setAvailableStock(0);
        slot.setStatus(PingpongTableSlot.STATUS_LOCKED);

        when(slotMapper.selectById(201L)).thenReturn(slot);
        when(orderItemMapper.countActiveUserHoldingSlot(1001L, 201L)).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> waitlistService.joinWaitlist(1001L, "wl-self-1", 201L));

        assertEquals(ErrorCode.ORDER_STATE_INVALID, ex.getErrorCode());
        verify(sysUserMapper, never()).deductBalance(anyLong(), any());
        verify(waitlistOrderMapper, never()).insert(any(WaitlistOrder.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void joinWaitlistSucceedsWhenSlotHeldByAnotherUser() {
        PingpongTableSlot slot = tableSlot(201L);
        slot.setAvailableStock(0);
        slot.setStatus(PingpongTableSlot.STATUS_LOCKED);
        SysUser user = new SysUser();
        user.setId(1002L);
        user.setCreditScore(100);
        ZSetOperations<String, String> zSetOps = mock(ZSetOperations.class);

        when(slotMapper.selectById(201L)).thenReturn(slot);
        when(orderItemMapper.countActiveUserHoldingSlot(1002L, 201L)).thenReturn(0L);
        when(sysUserMapper.selectById(1002L)).thenReturn(user);
        when(sysUserMapper.deductBalance(1002L, slot.getPrice())).thenReturn(1);
        when(stringRedisTemplate.opsForZSet()).thenReturn(zSetOps);
        when(zSetOps.count(any(), eq(Double.NEGATIVE_INFINITY), any(Double.class))).thenReturn(2L);

        WaitlistService.WaitlistJoinResult res = waitlistService.joinWaitlist(1002L, "wl-other-1", 201L);

        assertEquals(201L, res.slotId());
        assertEquals(3L, res.currentRank());
        verify(waitlistOrderMapper).insert(any(WaitlistOrder.class));
    }

    @Test
    void handleSlotReleasedRemovesZSetOnlyAfterDbCommit() {
        PingpongTableSlot slot = tableSlot(201L);
        WaitlistOrder wl = waitingOrder(7001L, 1002L, 201L);
        BookingOrder order = fulfilledOrder(9001L, 1002L);

        when(consumeRecordMapper.selectCount(any())).thenReturn(0L);
        when(slotMapper.selectById(201L)).thenReturn(slot);
        when(stockLuaService.peekTopWaitlistId(201L)).thenReturn(7001L);
        when(waitlistOrderMapper.selectById(7001L)).thenReturn(wl);
        when(mqConsumeService.tryClaim(
                MqConstants.GROUP_WAITLIST, "evt-1", MqConstants.DONGLIN_WAITLIST_TOPIC, MqConsumeRecord.STATUS_SUCCESS))
                .thenReturn(true);
        when(bookingCoreService.createWaitlistFulfilledOrderInTx(7001L, 1002L, slot, wl.getFrozenAmount()))
                .thenReturn(order);
        when(waitlistOrderMapper.markFulfilled(7001L, 9001L)).thenReturn(1);

        waitlistService.handleSlotReleased(
                new SlotReleasedMessage("evt-1", 1L, 201L, 8001L, SlotReleaseReason.USER_CANCELLED));

        InOrder orderCheck = inOrder(stockLuaService, waitlistOrderMapper, stockLuaService);
        orderCheck.verify(stockLuaService).peekTopWaitlistId(201L);
        orderCheck.verify(waitlistOrderMapper).markFulfilled(7001L, 9001L);
        orderCheck.verify(stockLuaService).removeWaitlistId(201L, 7001L);
        verify(slotMapper, never()).batchRestoreStock(any());
    }

    @Test
    void handleSlotReleasedPreservesZSetMemberWhenDbTransactionThrows() {
        PingpongTableSlot slot = tableSlot(201L);
        WaitlistOrder wl = waitingOrder(7001L, 1002L, 201L);

        when(consumeRecordMapper.selectCount(any())).thenReturn(0L);
        when(slotMapper.selectById(201L)).thenReturn(slot);
        when(stockLuaService.peekTopWaitlistId(201L)).thenReturn(7001L);
        when(waitlistOrderMapper.selectById(7001L)).thenReturn(wl);
        when(mqConsumeService.tryClaim(
                MqConstants.GROUP_WAITLIST, "evt-db-err", MqConstants.DONGLIN_WAITLIST_TOPIC, MqConsumeRecord.STATUS_SUCCESS))
                .thenReturn(true);
        when(bookingCoreService.createWaitlistFulfilledOrderInTx(7001L, 1002L, slot, wl.getFrozenAmount()))
                .thenThrow(new RuntimeException("MySQL connection lost"));

        RuntimeException ex = assertThrows(RuntimeException.class, () -> waitlistService.handleSlotReleased(
                new SlotReleasedMessage("evt-db-err", 1L, 201L, 8001L, SlotReleaseReason.TIMEOUT_CLOSED)));

        assertEquals("MySQL connection lost", ex.getMessage());
        verify(stockLuaService, never()).removeWaitlistId(anyLong(), anyLong());
        verify(slotMapper, never()).batchRestoreStock(any());
    }

    @Test
    void handleSlotReleasedEvictsCancelledHeadAndFulfillsNextWaiter() {
        PingpongTableSlot slot = tableSlot(201L);
        WaitlistOrder cancelled = waitingOrder(7001L, 1002L, 201L);
        cancelled.setStatus(WaitlistOrder.STATUS_CANCELLED);
        WaitlistOrder nextValid = waitingOrder(7002L, 1003L, 201L);
        BookingOrder order = fulfilledOrder(9002L, 1003L);

        when(consumeRecordMapper.selectCount(any())).thenReturn(0L);
        when(slotMapper.selectById(201L)).thenReturn(slot);
        when(stockLuaService.peekTopWaitlistId(201L)).thenReturn(7001L, 7002L);
        when(waitlistOrderMapper.selectById(7001L)).thenReturn(cancelled);
        when(waitlistOrderMapper.selectById(7002L)).thenReturn(nextValid);
        when(mqConsumeService.tryClaim(
                MqConstants.GROUP_WAITLIST, "evt-2", MqConstants.DONGLIN_WAITLIST_TOPIC, MqConsumeRecord.STATUS_SUCCESS))
                .thenReturn(true);
        when(bookingCoreService.createWaitlistFulfilledOrderInTx(7002L, 1003L, slot, nextValid.getFrozenAmount()))
                .thenReturn(order);
        when(waitlistOrderMapper.markFulfilled(7002L, 9002L)).thenReturn(1);

        waitlistService.handleSlotReleased(
                new SlotReleasedMessage("evt-2", 1L, 201L, 8001L, SlotReleaseReason.USER_CANCELLED));

        verify(stockLuaService).removeWaitlistId(201L, 7001L);
        verify(stockLuaService).removeWaitlistId(201L, 7002L);
        verify(slotMapper, never()).batchRestoreStock(any());
    }

    @Test
    void handleSlotReleasedDoesNotRemoveHeadWhenEventAlreadyConsumed() {
        PingpongTableSlot slot = tableSlot(201L);
        WaitlistOrder wl = waitingOrder(7001L, 1002L, 201L);

        when(consumeRecordMapper.selectCount(any())).thenReturn(0L);
        when(slotMapper.selectById(201L)).thenReturn(slot);
        when(stockLuaService.peekTopWaitlistId(201L)).thenReturn(7001L);
        when(waitlistOrderMapper.selectById(7001L)).thenReturn(wl);
        when(mqConsumeService.tryClaim(
                MqConstants.GROUP_WAITLIST, "evt-dup", MqConstants.DONGLIN_WAITLIST_TOPIC, MqConsumeRecord.STATUS_SUCCESS))
                .thenReturn(false);

        waitlistService.handleSlotReleased(
                new SlotReleasedMessage("evt-dup", 1L, 201L, 8001L, SlotReleaseReason.USER_CANCELLED));

        verify(stockLuaService, never()).removeWaitlistId(anyLong(), anyLong());
        verify(slotMapper, never()).batchRestoreStock(any());
    }

    @Test
    void handleSlotReleasedRestoresPublicPoolWhenQueueEmpty() {
        PingpongTableSlot slot = tableSlot(201L);
        when(consumeRecordMapper.selectCount(any())).thenReturn(0L);
        when(slotMapper.selectById(201L)).thenReturn(slot);
        when(stockLuaService.peekTopWaitlistId(201L)).thenReturn(null);
        when(mqConsumeService.tryClaim(
                MqConstants.GROUP_WAITLIST, "evt-empty", MqConstants.DONGLIN_WAITLIST_TOPIC, MqConsumeRecord.STATUS_SUCCESS))
                .thenReturn(true);

        waitlistService.handleSlotReleased(
                new SlotReleasedMessage("evt-empty", 1L, 201L, 8001L, SlotReleaseReason.USER_CANCELLED));

        verify(slotMapper).batchRestoreStock(List.of(201L));
        verify(stockLuaService).restoreStockIfPresent(1L, 201L);
        verify(slotBitmapService).setSlotOccupied(eq(1L), eq(slot.getBookingDate()), eq(1L), eq(22), eq(false));
    }

    private PingpongTableSlot tableSlot(Long slotId) {
        PingpongTableSlot s = new PingpongTableSlot();
        s.setId(slotId);
        s.setVenueId(1L);
        s.setTableId(1L);
        s.setResourceType(PingpongTableSlot.RESOURCE_TABLE);
        s.setBookingDate(LocalDate.now().plusDays(1));
        s.setSlotIndex(22);
        s.setStartTime(LocalTime.of(19, 0));
        s.setEndTime(LocalTime.of(19, 30));
        s.setPrice(new BigDecimal("40.00"));
        return s;
    }

    private WaitlistOrder waitingOrder(Long id, Long userId, Long slotId) {
        WaitlistOrder wl = new WaitlistOrder();
        wl.setId(id);
        wl.setUserId(userId);
        wl.setSlotId(slotId);
        wl.setStatus(WaitlistOrder.STATUS_WAITING);
        wl.setFrozenAmount(new BigDecimal("40.00"));
        wl.setExpireTime(LocalDateTime.now().plusHours(3));
        return wl;
    }

    private BookingOrder fulfilledOrder(Long orderId, Long userId) {
        BookingOrder order = new BookingOrder();
        order.setId(orderId);
        order.setUserId(userId);
        order.setStatus(BookingOrder.STATUS_BOOKED);
        return order;
    }
}
