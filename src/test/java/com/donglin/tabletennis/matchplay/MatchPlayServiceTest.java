package com.donglin.tabletennis.matchplay;

import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.matchplay.entity.MatchPlayParticipant;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MatchPlayServiceTest {

    @Mock
    private PingpongTableSlotMapper slotMapper;
    @Mock
    private BookingOrderMapper orderMapper;
    @Mock
    private BookingOrderItemMapper orderItemMapper;
    @Mock
    private MatchPlayRoomMapper roomMapper;
    @Mock
    private MatchPlayParticipantMapper participantMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private SlotBitmapService slotBitmapService;
    @Mock
    private StockLuaService stockLuaService;
    @Mock
    private MqConsumeService mqConsumeService;
    @Mock
    private MqProducerService mqProducerService;

    private MatchPlayService matchPlayService;

    @BeforeEach
    void setUp() {
        matchPlayService = new MatchPlayService(
                slotMapper, orderMapper, orderItemMapper, roomMapper, participantMapper,
                sysUserMapper, new SnowflakeIdGenerator(1, 1), slotBitmapService, stockLuaService, mqConsumeService, mqProducerService);
    }

    @Test
    void joinRejectsOutOfRangeEloScore() {
        SysUser user = user(1003L, 1400);
        MatchPlayRoom room = new MatchPlayRoom();
        room.setId(500L);
        room.setStatus(MatchPlayRoom.STATUS_MATCHING);
        room.setMinEloScore(1550);
        room.setMaxEloScore(1750);

        when(sysUserMapper.selectById(1003L)).thenReturn(user);
        when(roomMapper.selectById(500L)).thenReturn(room);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> matchPlayService.joinMatchRoom(1003L, 500L));
        assertEquals(ErrorCode.ELO_SCORE_NOT_MATCH, ex.getErrorCode());
        verify(sysUserMapper, never()).deductBalance(anyLong(), any());
    }

    @Test
    void longHorizonCreateDefersAbortDelayMessageForTwoStageDispatch() {
        SysUser host = user(1001L, 1650);
        LocalDate futureDate = LocalDate.now().plusDays(6);
        PingpongTableSlot slot = slot(801L, futureDate, LocalTime.of(19, 0));

        when(sysUserMapper.selectById(1001L)).thenReturn(host);
        when(slotMapper.selectOrderedByIds(List.of(801L))).thenReturn(List.of(slot));
        when(slotMapper.batchDeductStock(List.of(801L))).thenReturn(1);
        when(sysUserMapper.deductBalance(eq(1001L), any(BigDecimal.class))).thenReturn(1);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mqProducerService).runAfterCommit(any());

        MatchPlayService.MatchRoomDetailVO vo = matchPlayService.createMatchRoom(
                1001L, "m-req-1", 1L, List.of(801L), 1550, 1750, 2);

        assertEquals(0, vo.room().getAbortMsgSent());
        verify(sysUserMapper).deductBalance(1001L, new BigDecimal("40.00"));
        verify(mqProducerService, never()).sendMatchAbortDelay(any(), anyLong());
    }

    @Test
    void shortHorizonCreateDispatchesAbortDelayMessageDirectly() {
        SysUser host = user(1001L, 1650);
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        PingpongTableSlot slot = slot(802L, tomorrow, LocalTime.of(20, 0));

        when(sysUserMapper.selectById(1001L)).thenReturn(host);
        when(slotMapper.selectOrderedByIds(List.of(802L))).thenReturn(List.of(slot));
        when(slotMapper.batchDeductStock(List.of(802L))).thenReturn(1);
        when(sysUserMapper.deductBalance(eq(1001L), any(BigDecimal.class))).thenReturn(1);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mqProducerService).runAfterCommit(any());

        MatchPlayService.MatchRoomDetailVO vo = matchPlayService.createMatchRoom(
                1001L, "m-req-2", 1L, List.of(802L), 1550, 1750, 2);

        assertEquals(1, vo.room().getAbortMsgSent());
        verify(sysUserMapper).deductBalance(1001L, new BigDecimal("40.00"));
        verify(mqProducerService, times(1)).sendMatchAbortDelay(any(), anyLong());
    }

    @Test
    void lastJoinerFormsRoomAndUpdatesHostOrderToBooked() {
        SysUser joiner = user(1002L, 1700);
        MatchPlayRoom matching = new MatchPlayRoom();
        matching.setId(600L);
        matching.setHostOrderId(700L);
        matching.setStartTime(LocalDateTime.now().plusDays(1));
        matching.setMinEloScore(1550);
        matching.setMaxEloScore(1750);
        matching.setTargetPlayers(2);
        matching.setCurrentPlayers(1);
        matching.setStatus(MatchPlayRoom.STATUS_MATCHING);

        MatchPlayRoom formed = new MatchPlayRoom();
        formed.setId(600L);
        formed.setHostOrderId(700L);
        formed.setStartTime(matching.getStartTime());
        formed.setTargetPlayers(2);
        formed.setCurrentPlayers(2);
        formed.setStatus(MatchPlayRoom.STATUS_FORMED);

        when(sysUserMapper.selectById(1002L)).thenReturn(joiner);
        when(roomMapper.selectById(600L)).thenReturn(matching, formed);
        when(roomMapper.incrementPlayerConditionally(600L)).thenReturn(1);
        when(participantMapper.selectList(any())).thenReturn(List.of(new MatchPlayParticipant()));

        MatchPlayService.MatchRoomDetailVO vo = matchPlayService.joinMatchRoom(1002L, 600L);

        assertEquals(MatchPlayRoom.STATUS_FORMED, vo.room().getStatus());
        verify(sysUserMapper, never()).deductBalance(anyLong(), any());
        verify(orderMapper).updateStatus(700L, BookingOrder.STATUS_MATCHING_PAID, BookingOrder.STATUS_BOOKED);
    }

    @Test
    void createMatchRoomRejectsRobotSlot() {
        SysUser host = user(1001L, 1650);
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        PingpongTableSlot courtSlot = slot(803L, tomorrow, LocalTime.of(19, 0));
        PingpongTableSlot robotSlot = slot(903L, tomorrow, LocalTime.of(19, 0));
        robotSlot.setTableId(100L);
        robotSlot.setResourceType(PingpongTableSlot.RESOURCE_ROBOT);

        when(sysUserMapper.selectById(1001L)).thenReturn(host);
        when(slotMapper.selectOrderedByIds(List.of(803L, 903L))).thenReturn(List.of(courtSlot, robotSlot));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> matchPlayService.createMatchRoom(
                        1001L, "m-req-robot", 1L, List.of(803L, 903L), 1550, 1750, 2));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        verify(slotMapper, never()).batchDeductStock(any());
        verify(sysUserMapper, never()).deductBalance(anyLong(), any());
    }

    private SysUser user(Long id, int elo) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setEloScore(elo);
        u.setCreditScore(100);
        u.setBalance(new BigDecimal("1000.00"));
        return u;
    }

    private PingpongTableSlot slot(Long id, LocalDate date, LocalTime start) {
        PingpongTableSlot s = new PingpongTableSlot();
        s.setId(id);
        s.setVenueId(1L);
        s.setTableId(1L);
        s.setResourceType(PingpongTableSlot.RESOURCE_TABLE);
        s.setBookingDate(date);
        s.setSlotIndex(22);
        s.setStartTime(start);
        s.setEndTime(start.plusMinutes(30));
        s.setPrice(new BigDecimal("40.00"));
        s.setAvailableStock(1);
        s.setStatus(PingpongTableSlot.STATUS_AVAILABLE);
        return s;
    }
}
