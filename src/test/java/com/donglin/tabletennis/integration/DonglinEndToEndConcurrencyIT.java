package com.donglin.tabletennis.integration;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.booking.BookingRouterService;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.matchplay.MatchPlayService;
import com.donglin.tabletennis.matchplay.entity.MatchPlayParticipant;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayParticipantMapper;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayRoomMapper;
import com.donglin.tabletennis.mq.MqConstants;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.mq.mapper.MqConsumeRecordMapper;
import com.donglin.tabletennis.mq.message.HotBookingMessage;
import com.donglin.tabletennis.slot.SlotBitmapMath;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.slot.SlotService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.task.PreDeductReconcileTask;
import com.donglin.tabletennis.waitlist.WaitlistService;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真环境（MySQL 8.4 + Redis 7 + RocketMQ 5）全链路与高并发集成测试。
 * <p>
 * 仅在环境变量 DONGLIN_IT_ENABLED=true 时执行，避免常规本地单元测试依赖外部基础设施。
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "DONGLIN_IT_ENABLED", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DonglinEndToEndConcurrencyIT {

    private static final Long VENUE_ID = 1L;
    private static final LocalDate TEST_DATE = LocalDate.now().plusDays(15);

    @Autowired
    private SlotService slotService;
    @Autowired
    private SlotBitmapService slotBitmapService;
    @Autowired
    private PingpongTableSlotMapper slotMapper;
    @Autowired
    private BookingRouterService bookingRouterService;
    @Autowired
    private BookingCoreService bookingCoreService;
    @Autowired
    private BookingOrderMapper orderMapper;
    @Autowired
    private BookingOrderItemMapper orderItemMapper;
    @Autowired
    private StockLuaService stockLuaService;
    @Autowired
    private PreDeductReconcileTask preDeductReconcileTask;
    @Autowired
    private MatchPlayService matchPlayService;
    @Autowired
    private MatchPlayRoomMapper matchPlayRoomMapper;
    @Autowired
    private MatchPlayParticipantMapper participantMapper;
    @Autowired
    private WaitlistService waitlistService;
    @Autowired
    private WaitlistOrderMapper waitlistOrderMapper;
    @Autowired
    private MqConsumeRecordMapper consumeRecordMapper;
    @Autowired
    private SysUserMapper sysUserMapper;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private List<PingpongTableSlot> table1Slots;
    private List<PingpongTableSlot> table2Slots;
    private List<PingpongTableSlot> table3Slots;
    private List<PingpongTableSlot> robotSlots;

    @BeforeAll
    void initCleanDay() {
        cleanupTestData();
        resetTestUserBalances();
        slotService.generateDailySlots(VENUE_ID, TEST_DATE, true);
        table1Slots = loadTableSlots(1L);
        table2Slots = loadTableSlots(2L);
        table3Slots = loadTableSlots(3L);
        robotSlots = loadTableSlots(100L);
    }

    @AfterAll
    void tearDownCleanDay() {
        cleanupTestData();
        resetTestUserBalances();
    }

    @Test
    @Order(1)
    void bitmapExactAndSlidingWindowRetrieval() throws InterruptedException {
        // 19:00-21:00 初始 4 张台全部空闲
        List<SlotService.ExactAvailableTableVO> before = slotService.findExactAvailableTables(
                VENUE_ID, TEST_DATE, LocalTime.of(19, 0), LocalTime.of(21, 0), null);
        assertEquals(4, before.size());

        // 占用 1 号台 19:30-20:00（slot 23，属于 HOT_ASYNC，会走异步消费落库并更新 BitMap）
        PingpongTableSlot slot23 = table1Slots.get(23);
        String bmReqId = "it-bm-" + UUID.randomUUID();
        bookingRouterService.submitBooking(1001L, bmReqId, VENUE_ID, List.of(slot23.getId()));
        assertNotNull(awaitOrderByRequestId(bmReqId, Duration.ofSeconds(15)), "异步消费落库应完成");

        List<SlotService.ExactAvailableTableVO> after = slotService.findExactAvailableTables(
                VENUE_ID, TEST_DATE, LocalTime.of(19, 0), LocalTime.of(21, 0), null);
        long bmDeadline = System.currentTimeMillis() + 3_000L;
        while (after.stream().anyMatch(t -> t.tableId().equals(1L)) && System.currentTimeMillis() < bmDeadline) {
            Thread.sleep(100);
            after = slotService.findExactAvailableTables(
                    VENUE_ID, TEST_DATE, LocalTime.of(19, 0), LocalTime.of(21, 0), null);
        }
        assertFalse(after.stream().anyMatch(t -> t.tableId().equals(1L)), "1号台不应再出现在19:00-21:00精确结果中");
        assertEquals(3, after.size());

        // 18:00-22:00 滑动窗口找连续 4 槽(2小时)，1号台因 slot23 被占，只剩 20:00-22:00 (24,25,26,27 仅1个起点24)
        List<SlotService.WindowAvailableTableVO> window = slotService.findWindowAvailableTables(
                VENUE_ID, TEST_DATE, LocalTime.of(18, 0), LocalTime.of(22, 0), 4, "VIP_RAINBOW");
        SlotService.WindowAvailableTableVO t1 = window.stream()
                .filter(w -> w.tableId().equals(1L))
                .findFirst()
                .orElseThrow();
        assertEquals(1, t1.availableRanges().size());
        assertEquals(24, t1.availableRanges().get(0).startSlotIndex());
    }

    @Test
    @Order(2)
    void crossOverlappingConcurrentSyncBookingsZeroDeadlockAndNoOversell() throws Exception {
        // 3号台 NORMAL_SYNC 闲时槽 10, 11, 12（13:00-14:30）
        Long slotA = table3Slots.get(10).getId();
        Long slotB = table3Slots.get(11).getId();
        Long slotC = table3Slots.get(12).getId();

        int threads = 20;
        ExecutorService pool = newNamedFixedPool(threads, "sync-booking-it-");
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger insufficientCount = new AtomicInteger();
        List<Throwable> unexpectedErrors = new CopyOnWriteArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    // 故意交叉且乱序传参：[B, A] vs [B, C]，验证 Lock Ordering 零死锁
                    List<Long> reqSlots = (idx % 2 == 0) ? List.of(slotB, slotA) : List.of(slotB, slotC);
                    bookingRouterService.submitBooking(
                            1001L + (idx % 5),
                            "it-sync-" + idx + "-" + UUID.randomUUID(),
                            VENUE_ID,
                            reqSlots);
                    successCount.incrementAndGet();
                } catch (BusinessException ex) {
                    if (ex.getErrorCode() == ErrorCode.SLOT_STOCK_INSUFFICIENT) {
                        insufficientCount.incrementAndGet();
                    } else {
                        unexpectedErrors.add(ex);
                    }
                } catch (Throwable ex) {
                    unexpectedErrors.add(ex);
                }
            });
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS));
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

        assertTrue(unexpectedErrors.isEmpty(), "不允许出现任何死锁或系统异常: " + unexpectedErrors);
        assertEquals(1, successCount.get(), "交叉连场只能成功1个请求");
        assertEquals(threads - 1, insufficientCount.get());

        // 校验共享槽位 slotB 只被扣为 0 且状态正确转为 LOCKED
        PingpongTableSlot latestB = slotMapper.selectById(slotB);
        assertEquals(0, latestB.getAvailableStock());
        assertEquals(PingpongTableSlot.STATUS_LOCKED, latestB.getStatus());
    }

    @Test
    @Order(3)
    void hotAsyncConcurrentAndOrphanPreDeductReconcilePreventsOversell() throws Exception {
        // 2号台黄金时段槽 22, 23 + 发球机槽 22
        Long hotSlot22 = table2Slots.get(22).getId();
        Long hotSlot23 = table2Slots.get(23).getId();
        Long robot22 = robotSlots.get(22).getId();

        int threads = 20;
        ExecutorService pool = newNamedFixedPool(threads, "hot-booking-it-");
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<String> acceptedRequestIds = new CopyOnWriteArrayList<>();
        AtomicInteger rejectedCount = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    String reqId = "it-hot-" + idx + "-" + UUID.randomUUID();
                    BookingRouterService.BookingSubmitResult res = bookingRouterService.submitBooking(
                            1001L + (idx % 5), reqId, VENUE_ID, List.of(robot22, hotSlot23, hotSlot22));
                    if ("PROCESSING".equals(res.status())) {
                        acceptedRequestIds.add(reqId);
                    }
                } catch (BusinessException ex) {
                    if (ex.getErrorCode() == ErrorCode.SLOT_STOCK_INSUFFICIENT
                            || ex.getErrorCode() == ErrorCode.ROBOT_LIMIT_EXCEEDED) {
                        rejectedCount.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS));
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

        assertEquals(1, acceptedRequestIds.size(), "黄金时段连场 Lua 原子预扣只能放行1笔");
        assertEquals(threads - 1, rejectedCount.get());

        String wonReqId = acceptedRequestIds.get(0);
        BookingOrder asyncOrder = awaitOrderByRequestId(wonReqId, Duration.ofSeconds(15));
        assertNotNull(asyncOrder, "RocketMQ HotBookingConsumer 应在15秒内完成异步落单");
        assertEquals(BookingOrder.STATUS_PENDING_PAYMENT, asyncOrder.getStatus());

        // 模拟 JVM 崩溃：2号台槽 24 先 Lua 预扣成功，但故意不发 MQ
        Long hotSlot24 = table2Slots.get(24).getId();
        String orphanReqId = "it-orphan-" + UUID.randomUUID();
        long preRes = stockLuaService.preDeduct(VENUE_ID, orphanReqId, List.of(hotSlot24));
        assertEquals(1L, preRes);
        assertEquals("0", stringRedisTemplate.opsForValue().get(RedisKeyConstants.slotStockKey(VENUE_ID, hotSlot24)));

        // 触发对账任务立即扫描回收（thresholdMs=0）
        int reconciled = preDeductReconcileTask.reconcileVenue(VENUE_ID, 0L);
        assertTrue(reconciled >= 1);
        assertEquals("1", stringRedisTemplate.opsForValue().get(RedisKeyConstants.slotStockKey(VENUE_ID, hotSlot24)),
                "孤儿流水回补后 Redis 库存必须恢复为 1");

        // 模拟迟到的 MQ 消息到达消费者：应被 ABORTED_BY_RECONCILE 幂等拦截丢弃，绝不落单
        BookingOrder lateOrder = bookingCoreService.consumeHotBookingInTx(
                new HotBookingMessage(orphanReqId, 1001L, VENUE_ID, List.of(hotSlot24)));
        assertNull(lateOrder, "被对账拦截后的迟到 MQ 绝不能再次落单");
        assertEquals(1, slotMapper.selectById(hotSlot24).getAvailableStock());
    }

    @Test
    @Order(4)
    void matchPlayAbortAutomaticallyFulfillsWaitlistOrderly() throws Exception {
        // 用 1 号台槽 20（18:00-18:30）发起 1600-1750 积分约球局
        Long slot20Id = table1Slots.get(20).getId();
        String hostReq = "it-mp-" + UUID.randomUUID();
        MatchPlayService.MatchRoomDetailVO roomVo = matchPlayService.createMatchRoom(
                1001L, hostReq, VENUE_ID, List.of(slot20Id), 1600, 1750, 2);
        Long roomId = roomVo.room().getId();

        // 低积分用户 carol (1400) 必须被准入校验拦截
        BusinessException eloEx = assertThrows(BusinessException.class,
                () -> matchPlayService.joinMatchRoom(1003L, roomId));
        assertEquals(ErrorCode.ELO_SCORE_NOT_MATCH, eloEx.getErrorCode());

        // 用户 bob (1002) 加入该槽位候补队列
        WaitlistService.WaitlistJoinResult wlRes = waitlistService.joinWaitlist(
                1002L, "it-wl-" + UUID.randomUUID(), slot20Id);
        assertNotNull(wlRes.waitlistId());

        // 模拟开赛前 2 小时流局事件
        boolean aborted = matchPlayService.abortUnfilledRoom(roomId, 0);
        assertTrue(aborted);
        assertEquals(MatchPlayRoom.STATUS_UNFILLED_CANCELLED,
                matchPlayRoomMapper.selectById(roomId).getStatus());

        // 等待 WaitlistConsumer 顺序消费 SLOT_RELEASED 将槽位自动过户给 bob
        WaitlistOrder fulfilledWl = awaitWaitlistFulfilled(wlRes.waitlistId(), Duration.ofSeconds(15));
        assertNotNull(fulfilledWl, "流局触发的 SLOT_RELEASED 应自动将候补单转正");
        assertEquals(WaitlistOrder.STATUS_FULFILLED, fulfilledWl.getStatus());
        assertNotNull(fulfilledWl.getFulfilledOrderId());

        BookingOrder turnedOrder = orderMapper.selectById(fulfilledWl.getFulfilledOrderId());
        assertEquals(BookingOrder.TYPE_WAITLIST_TURN, turnedOrder.getOrderType());
        assertEquals(BookingOrder.STATUS_BOOKED, turnedOrder.getStatus());
        assertEquals(1002L, turnedOrder.getUserId());
    }

    @Test
    @Order(5)
    void cancelOrderWithEmptyWaitlistRestoresPublicPoolAndBitmap() throws Exception {
        // 3号台空闲槽 15（15:30-16:00），无候补排队
        Long slot15Id = table3Slots.get(15).getId();
        BookingRouterService.BookingSubmitResult res = bookingRouterService.submitBooking(
                1005L, "it-cancel-" + UUID.randomUUID(), VENUE_ID, List.of(slot15Id));
        assertNotNull(res.orderId());
        assertEquals(0, slotMapper.selectById(slot15Id).getAvailableStock());

        // 取消订单，等待 SLOT_RELEASED 顺序消费者归还公海池
        bookingCoreService.cancelOrder(res.orderId(), 1005L);

        long deadline = System.currentTimeMillis() + 15_000L;
        PingpongTableSlot latest = slotMapper.selectById(slot15Id);
        while (System.currentTimeMillis() < deadline && latest.getAvailableStock() == 0) {
            Thread.sleep(200);
            latest = slotMapper.selectById(slot15Id);
        }
        assertEquals(1, latest.getAvailableStock(), "无候补时退订应恢复 MySQL 可用库存为 1");

        Map<Long, Integer> states = slotBitmapService.getTableStates(VENUE_ID, TEST_DATE, List.of(3L));
        int state = states.getOrDefault(3L, 0);
        assertTrue(SlotBitmapMath.isRangeFree(state, 15, 1), "无候补退订后 BitMap 对应槽位应清零恢复空闲");
    }

    @Test
    @Order(6)
    void singlesMatchFormsAndHostCancelRefundsFullAmount() {
        Long slot16Id = table3Slots.get(16).getId();
        BigDecimal hostBalanceBefore = sysUserMapper.selectById(1001L).getBalance();
        BigDecimal joinerBalanceBefore = sysUserMapper.selectById(1002L).getBalance();

        MatchPlayService.MatchRoomDetailVO created = matchPlayService.createMatchRoom(
                1001L, "it-mp-form-" + UUID.randomUUID(), VENUE_ID, List.of(slot16Id), 1600, 1750, 2);
        Long roomId = created.room().getId();
        Long hostOrderId = created.room().getHostOrderId();

        MatchPlayService.MatchRoomDetailVO joined = matchPlayService.joinMatchRoom(1002L, roomId);
        assertEquals(MatchPlayRoom.STATUS_FORMED, joined.room().getStatus());
        assertEquals(BookingOrder.STATUS_BOOKED, orderMapper.selectById(hostOrderId).getStatus());
        assertEquals(0, joinerBalanceBefore.compareTo(sysUserMapper.selectById(1002L).getBalance()),
                "加入者不应扣款");

        bookingCoreService.cancelOrder(hostOrderId, 1001L);
        assertEquals(MatchPlayRoom.STATUS_USER_CANCELLED, matchPlayRoomMapper.selectById(roomId).getStatus());
        assertEquals(0, hostBalanceBefore.compareTo(sysUserMapper.selectById(1001L).getBalance()),
                "发起人退订后应退还全额");
    }

    private List<PingpongTableSlot> loadTableSlots(Long tableId) {
        return slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, VENUE_ID)
                        .eq(PingpongTableSlot::getBookingDate, TEST_DATE)
                        .eq(PingpongTableSlot::getTableId, tableId)
                        .orderByAsc(PingpongTableSlot::getSlotIndex));
    }

    private BookingOrder awaitOrderByRequestId(String requestId, Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            BookingOrder order = orderMapper.selectOne(
                    new LambdaQueryWrapper<BookingOrder>().eq(BookingOrder::getRequestId, requestId));
            if (order != null) {
                return order;
            }
            Thread.sleep(200);
        }
        return null;
    }

    private WaitlistOrder awaitWaitlistFulfilled(Long waitlistId, Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            WaitlistOrder wl = waitlistOrderMapper.selectById(waitlistId);
            if (wl != null && WaitlistOrder.STATUS_FULFILLED.equals(wl.getStatus())) {
                return wl;
            }
            Thread.sleep(200);
        }
        return null;
    }

    private void resetTestUserBalances() {
        for (long uid = 1001L; uid <= 1005L; uid++) {
            SysUser u = new SysUser();
            u.setId(uid);
            u.setBalance(new BigDecimal("1000.00"));
            sysUserMapper.updateById(u);
        }
    }

    private void cleanupTestData() {
        List<PingpongTableSlot> oldSlots = slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, VENUE_ID)
                        .eq(PingpongTableSlot::getBookingDate, TEST_DATE));

        List<Long> slotIds = oldSlots.stream().map(PingpongTableSlot::getId).toList();
        if (!slotIds.isEmpty()) {
            List<BookingOrderItem> items = orderItemMapper.selectList(
                    new LambdaQueryWrapper<BookingOrderItem>().in(BookingOrderItem::getSlotId, slotIds));
            List<Long> orderIds = items.stream().map(BookingOrderItem::getOrderId).distinct().toList();
            if (!orderIds.isEmpty()) {
                List<BookingOrder> orders = orderMapper.selectBatchIds(orderIds);
                for (BookingOrder order : orders) {
                    stringRedisTemplate.delete(RedisKeyConstants.bookingReqKey(VENUE_ID, order.getRequestId()));
                    consumeRecordMapper.delete(new LambdaQueryWrapper<MqConsumeRecord>()
                            .eq(MqConsumeRecord::getBusinessKey, order.getRequestId()));
                }
                orderItemMapper.delete(new LambdaQueryWrapper<BookingOrderItem>().in(BookingOrderItem::getOrderId, orderIds));
                orderMapper.deleteBatchIds(orderIds);
            }
            waitlistOrderMapper.delete(new LambdaQueryWrapper<WaitlistOrder>().in(WaitlistOrder::getSlotId, slotIds));
            for (Long sid : slotIds) {
                stringRedisTemplate.delete(RedisKeyConstants.slotStockKey(VENUE_ID, sid));
                stringRedisTemplate.delete(RedisKeyConstants.slotMetaKey(sid));
                stringRedisTemplate.delete(RedisKeyConstants.waitlistKey(sid));
                stringRedisTemplate.delete(RedisKeyConstants.robotUserLimitKey(VENUE_ID, sid));
            }
        }

        List<MatchPlayRoom> rooms = matchPlayRoomMapper.selectList(
                new LambdaQueryWrapper<MatchPlayRoom>()
                        .eq(MatchPlayRoom::getVenueId, VENUE_ID)
                        .eq(MatchPlayRoom::getBookingDate, TEST_DATE));
        List<Long> roomIds = rooms.stream().map(MatchPlayRoom::getId).toList();
        if (!roomIds.isEmpty()) {
            participantMapper.delete(new LambdaQueryWrapper<MatchPlayParticipant>().in(MatchPlayParticipant::getRoomId, roomIds));
            matchPlayRoomMapper.deleteBatchIds(roomIds);
        }

        slotMapper.delete(new LambdaQueryWrapper<PingpongTableSlot>()
                .eq(PingpongTableSlot::getVenueId, VENUE_ID)
                .eq(PingpongTableSlot::getBookingDate, TEST_DATE));

        for (long tableId : List.of(1L, 2L, 3L, 4L, 100L)) {
            stringRedisTemplate.delete(RedisKeyConstants.bitmapTableKey(VENUE_ID, TEST_DATE, tableId));
        }
        stringRedisTemplate.delete(RedisKeyConstants.preDeductLogKey(VENUE_ID));

        // 清理测试生成的 it- 前缀消费幂等记录
        consumeRecordMapper.delete(new LambdaQueryWrapper<MqConsumeRecord>()
                .likeRight(MqConsumeRecord::getBusinessKey, "it-"));
        consumeRecordMapper.delete(new LambdaQueryWrapper<MqConsumeRecord>()
                .likeRight(MqConsumeRecord::getBusinessKey, "DL"));
    }

    private ExecutorService newNamedFixedPool(int threads, String prefix) {
        AtomicInteger seq = new AtomicInteger(1);
        ThreadFactory factory = r -> new Thread(r, prefix + seq.getAndIncrement());
        return new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(threads), factory);
    }
}
