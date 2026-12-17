package com.donglin.tabletennis.slot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.cache.SlotMetaCacheService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 时间槽生成与 BitMap 极速检索服务。
 *
 * @author donglin
 */
@Service
@RequiredArgsConstructor
public class SlotService {

    private static final int GOLDEN_HOUR_START_SLOT_INDEX = 20;
    private static final long REDIS_STOCK_TTL_DAYS = 8L;
    private static final String BITMAP_WIDTH_FORMAT = "%28s";

    private final VenueMapper venueMapper;
    private final PingpongTableMapper pingpongTableMapper;
    private final PingpongTableSlotMapper slotMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final WaitlistOrderMapper waitlistOrderMapper;
    private final SlotBitmapService slotBitmapService;
    private final SlotMetaCacheService slotMetaCacheService;
    private final SnowflakeIdGenerator idGenerator;
    private final StringRedisTemplate stringRedisTemplate;
    private final MqProducerService mqProducerService;

    /**
     * 为指定球馆的某天幂等生成 28 个半小时时间槽（包含全部球台与共享发球机池），并初始化 BitMap 与热点 Redis 库存。
     */
    @Transactional(rollbackFor = Exception.class)
    public GenerateResult generateDailySlots(Long venueId, LocalDate date, boolean markGoldenHoursHot) {
        Venue venue = venueMapper.selectById(venueId);
        if (venue == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "球馆不存在");
        }
        List<PingpongTable> tables = pingpongTableMapper.selectList(
                new LambdaQueryWrapper<PingpongTable>()
                        .eq(PingpongTable::getVenueId, venueId)
                        .eq(PingpongTable::getStatus, PingpongTable.STATUS_ACTIVE));
        if (tables.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "球馆下暂无可用球台");
        }

        List<PingpongTableSlot> existingSlots = slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, venueId)
                        .eq(PingpongTableSlot::getBookingDate, date));
        Set<String> existingKeys = existingSlots.stream()
                .map(s -> s.getTableId() + "#" + s.getSlotIndex())
                .collect(Collectors.toSet());

        List<PingpongTableSlot> allDaySlots = new ArrayList<>(existingSlots);
        List<PingpongTableSlot> newlyCreatedSlots = new ArrayList<>();
        int createdCount = 0;

        for (PingpongTable table : tables) {
            String resourceType = PingpongTable.TYPE_ROBOT.equals(table.getTableType())
                    ? PingpongTableSlot.RESOURCE_ROBOT
                    : PingpongTableSlot.RESOURCE_TABLE;
            int totalStock = table.getTotalStock() == null ? 1 : table.getTotalStock();

            for (int idx = 0; idx < SlotBitmapMath.TOTAL_SLOTS_PER_DAY; idx++) {
                String uniqueKey = table.getId() + "#" + idx;
                if (existingKeys.contains(uniqueKey)) {
                    continue;
                }
                LocalTime startTime = SlotBitmapMath.slotIndexToStartTime(idx);
                LocalTime endTime = SlotBitmapMath.slotIndexToEndTime(idx);
                // 18:00-22:00 黄金时段（slotIndex >= 20）可配置为 HOT_ASYNC 走 Redis+MQ 削峰
                String bookingMode = (markGoldenHoursHot && idx >= GOLDEN_HOUR_START_SLOT_INDEX)
                        ? PingpongTableSlot.MODE_HOT_ASYNC
                        : PingpongTableSlot.MODE_NORMAL_SYNC;

                PingpongTableSlot slot = new PingpongTableSlot();
                slot.setId(idGenerator.nextId());
                slot.setVenueId(venueId);
                slot.setTableId(table.getId());
                slot.setResourceType(resourceType);
                slot.setBookingDate(date);
                slot.setSlotIndex(idx);
                slot.setStartTime(startTime);
                slot.setEndTime(endTime);
                slot.setPrice(table.getBaseSlotPrice());
                slot.setBookingMode(bookingMode);
                slot.setTotalStock(totalStock);
                slot.setAvailableStock(totalStock);
                slot.setStatus(PingpongTableSlot.STATUS_AVAILABLE);
                slot.setVersion(0);
                slotMapper.insert(slot);
                allDaySlots.add(slot);
                newlyCreatedSlots.add(slot);
                createdCount++;
            }
        }

        // 事务提交后初始化 BitMap，并仅对本次新建槽位写入 Redis 库存与元数据（防止覆盖在途预扣库存）
        mqProducerService.runAfterCommit(() -> {
            slotBitmapService.rebuildVenueDateBitmaps(venueId, date);
            if (!newlyCreatedSlots.isEmpty()) {
                initHotRedisStocks(venueId, newlyCreatedSlots);
                slotMetaCacheService.cacheSlots(newlyCreatedSlots);
            }
        });
        return new GenerateResult(venueId, date, createdCount, allDaySlots.size());
    }

    /**
     * 精确时段连续空闲球台检索：使用 BitMap 按位与 `(state & mask) == 0` 极速判定。
     */
    public List<ExactAvailableTableVO> findExactAvailableTables(
            Long venueId, LocalDate date, LocalTime startTime, LocalTime endTime, String tableType) {
        int startSlot = SlotBitmapMath.startTimeToSlotIndex(startTime);
        int endSlotExclusive = SlotBitmapMath.endTimeToSlotIndexExclusive(endTime);
        if (endSlotExclusive <= startSlot) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "结束时间必须晚于开始时间");
        }
        int slotCount = endSlotExclusive - startSlot;

        List<PingpongTable> tables = loadCandidateTables(venueId, tableType);
        if (tables.isEmpty()) {
            return List.of();
        }
        List<Long> tableIds = tables.stream().map(PingpongTable::getId).toList();
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, tableIds);

        List<PingpongTable> matchedTables = tables.stream()
                .filter(t -> SlotBitmapMath.isRangeFree(states.getOrDefault(t.getId(), 0), startSlot, slotCount))
                .toList();
        if (matchedTables.isEmpty()) {
            return List.of();
        }

        // 仅对命中的球台查询具体 slotId，供前端直接下单
        List<Long> matchedIds = matchedTables.stream().map(PingpongTable::getId).toList();
        List<PingpongTableSlot> slots = slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, venueId)
                        .eq(PingpongTableSlot::getBookingDate, date)
                        .in(PingpongTableSlot::getTableId, matchedIds)
                        .ge(PingpongTableSlot::getSlotIndex, startSlot)
                        .lt(PingpongTableSlot::getSlotIndex, endSlotExclusive)
                        .orderByAsc(PingpongTableSlot::getSlotIndex));

        Map<Long, List<PingpongTableSlot>> slotMap = slots.stream()
                .collect(Collectors.groupingBy(PingpongTableSlot::getTableId));

        List<ExactAvailableTableVO> result = new ArrayList<>(matchedTables.size());
        for (PingpongTable table : matchedTables) {
            List<PingpongTableSlot> tableSlots = slotMap.getOrDefault(table.getId(), List.of());
            if (tableSlots.size() == slotCount) {
                result.add(new ExactAvailableTableVO(
                        table.getId(),
                        table.getTableNo(),
                        table.getTableName(),
                        table.getTableType(),
                        tableSlots.stream().map(PingpongTableSlot::getId).toList(),
                        tableSlots.stream().map(PingpongTableSlot::getBookingMode).toList()));
            }
        }
        return result;
    }

    /**
     * 滑动窗口检索：找出 [windowStart, windowEnd) 内任意连续 durationSlots 个半小时空闲的球台与可用时段。
     */
    public List<WindowAvailableTableVO> findWindowAvailableTables(
            Long venueId, LocalDate date, LocalTime windowStart, LocalTime windowEnd,
            int durationSlots, String tableType) {
        int startIdx = SlotBitmapMath.startTimeToSlotIndex(windowStart);
        int endIdxExclusive = SlotBitmapMath.endTimeToSlotIndexExclusive(windowEnd);
        if (durationSlots <= 0 || startIdx + durationSlots > endIdxExclusive) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "窗口时长不足以容纳所选连续槽位数");
        }

        List<PingpongTable> tables = loadCandidateTables(venueId, tableType);
        if (tables.isEmpty()) {
            return List.of();
        }
        List<Long> tableIds = tables.stream().map(PingpongTable::getId).toList();
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, tableIds);

        List<WindowAvailableTableVO> results = new ArrayList<>(tables.size());
        for (PingpongTable table : tables) {
            int state = states.getOrDefault(table.getId(), 0);
            List<Integer> freeStarts = SlotBitmapMath.findConsecutiveFreeStarts(
                    state, startIdx, endIdxExclusive, durationSlots);
            if (!freeStarts.isEmpty()) {
                List<TimeWindowRange> ranges = freeStarts.stream()
                        .map(s -> new TimeWindowRange(
                                s,
                                s + durationSlots - 1,
                                SlotBitmapMath.slotIndexToStartTime(s),
                                SlotBitmapMath.slotIndexToEndTime(s + durationSlots - 1)))
                        .toList();
                results.add(new WindowAvailableTableVO(
                        table.getId(), table.getTableNo(), table.getTableName(), table.getTableType(), ranges));
            }
        }
        return results;
    }

    /**
     * 返回全馆每张球台的全天 28 槽占用时间轴（基于 BitMap）。
     */
    public List<TableTimelineVO> getVenueTimeline(Long venueId, LocalDate date) {
        List<PingpongTable> tables = loadCandidateTables(venueId, null);
        if (tables.isEmpty()) {
            return List.of();
        }
        List<Long> tableIds = tables.stream().map(PingpongTable::getId).toList();
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, tableIds);

        List<TableTimelineVO> list = new ArrayList<>(tables.size());
        for (PingpongTable table : tables) {
            int state = states.getOrDefault(table.getId(), 0);
            List<Boolean> occupiedFlags = new ArrayList<>(SlotBitmapMath.TOTAL_SLOTS_PER_DAY);
            for (int i = 0; i < SlotBitmapMath.TOTAL_SLOTS_PER_DAY; i++) {
                occupiedFlags.add(((state >>> i) & 1) != 0);
            }
            list.add(new TableTimelineVO(
                    table.getId(), table.getTableNo(), table.getTableName(), table.getTableType(),
                    Integer.toBinaryString(state), occupiedFlags));
        }
        return list;
    }

    /**
     * 查询球馆某日全部球台及共享发球机的时间槽网格（供前端可视化选择连场与候补）。
     */
    public VenueSlotGridVO getVenueSlotGrid(Long venueId, LocalDate date) {
        return getVenueSlotGrid(venueId, date, null);
    }

    /**
     * 查询球馆某日全部球台及共享发球机的时间槽网格（若已登录则附带当前用户的预订与候补归属标记）。
     */
    public VenueSlotGridVO getVenueSlotGrid(Long venueId, LocalDate date, Long currentUserId) {
        List<PingpongTable> allTables = pingpongTableMapper.selectList(
                new LambdaQueryWrapper<PingpongTable>()
                        .eq(PingpongTable::getVenueId, venueId)
                        .eq(PingpongTable::getStatus, PingpongTable.STATUS_ACTIVE)
                        .orderByAsc(PingpongTable::getTableNo));
        List<PingpongTable> courts = allTables.stream()
                .filter(t -> !PingpongTable.TYPE_ROBOT.equals(t.getTableType()))
                .toList();
        PingpongTable robot = allTables.stream()
                .filter(t -> PingpongTable.TYPE_ROBOT.equals(t.getTableType()))
                .findFirst()
                .orElse(null);

        List<PingpongTableSlot> daySlots = slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, venueId)
                        .eq(PingpongTableSlot::getBookingDate, date)
                        .orderByAsc(PingpongTableSlot::getSlotIndex));
        Map<Long, List<PingpongTableSlot>> slotMap = daySlots.stream()
                .collect(Collectors.groupingBy(PingpongTableSlot::getTableId));

        Set<Long> bookedSlotIds = Set.of();
        Set<Long> waitlistedSlotIds = Set.of();
        if (currentUserId != null && !daySlots.isEmpty()) {
            List<Long> activeBooked = orderItemMapper.findActiveSlotIdsByUserAndVenueDate(currentUserId, venueId, date);
            if (activeBooked != null && !activeBooked.isEmpty()) {
                bookedSlotIds = new HashSet<>(activeBooked);
            }
            List<Long> daySlotIds = daySlots.stream().map(PingpongTableSlot::getId).toList();
            List<WaitlistOrder> activeWaitlists = waitlistOrderMapper.selectList(
                    new LambdaQueryWrapper<WaitlistOrder>()
                            .eq(WaitlistOrder::getUserId, currentUserId)
                            .eq(WaitlistOrder::getStatus, WaitlistOrder.STATUS_WAITING)
                            .in(WaitlistOrder::getSlotId, daySlotIds));
            if (activeWaitlists != null && !activeWaitlists.isEmpty()) {
                waitlistedSlotIds = activeWaitlists.stream()
                        .map(WaitlistOrder::getSlotId)
                        .collect(Collectors.toSet());
            }
        }

        List<Long> courtIds = courts.stream().map(PingpongTable::getId).toList();
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, courtIds);

        List<TableSlotRowVO> tableRows = new ArrayList<>(courts.size());
        for (PingpongTable table : courts) {
            int state = states.getOrDefault(table.getId(), 0);
            String paddedBinary = String.format(BITMAP_WIDTH_FORMAT, Integer.toBinaryString(state)).replace(' ', '0');
            List<SlotCellVO> cells = toSlotCells(slotMap.getOrDefault(table.getId(), List.of()), bookedSlotIds, waitlistedSlotIds);
            tableRows.add(new TableSlotRowVO(
                    table.getId(), table.getTableNo(), table.getTableName(), table.getTableType(),
                    table.getTotalStock(), paddedBinary, cells));
        }

        TableSlotRowVO robotRow = null;
        if (robot != null) {
            List<SlotCellVO> robotCells = toSlotCells(slotMap.getOrDefault(robot.getId(), List.of()), bookedSlotIds, waitlistedSlotIds);
            robotRow = new TableSlotRowVO(
                    robot.getId(), robot.getTableNo(), robot.getTableName(), robot.getTableType(),
                    robot.getTotalStock(), null, robotCells);
        }
        return new VenueSlotGridVO(venueId, date, tableRows, robotRow);
    }

    private List<SlotCellVO> toSlotCells(
            List<PingpongTableSlot> slots, Set<Long> bookedSlotIds, Set<Long> waitlistedSlotIds) {
        return slots.stream()
                .map(s -> new SlotCellVO(
                        s.getId(), s.getSlotIndex(), s.getStartTime(), s.getEndTime(),
                        s.getPrice(), s.getBookingMode(), s.getTotalStock(), s.getAvailableStock(), s.getStatus(),
                        bookedSlotIds.contains(s.getId()), waitlistedSlotIds.contains(s.getId())))
                .toList();
    }

    private List<PingpongTable> loadCandidateTables(Long venueId, String tableType) {
        LambdaQueryWrapper<PingpongTable> wrapper = new LambdaQueryWrapper<PingpongTable>()
                .eq(PingpongTable::getVenueId, venueId)
                .eq(PingpongTable::getStatus, PingpongTable.STATUS_ACTIVE)
                .ne(PingpongTable::getTableType, PingpongTable.TYPE_ROBOT)
                .orderByAsc(PingpongTable::getTableNo);
        if (tableType != null && !tableType.isBlank()) {
            wrapper.eq(PingpongTable::getTableType, tableType);
        }
        return pingpongTableMapper.selectList(wrapper);
    }

    private void initHotRedisStocks(Long venueId, List<PingpongTableSlot> slots) {
        long ttlSeconds = Duration.ofDays(REDIS_STOCK_TTL_DAYS).getSeconds();
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PingpongTableSlot slot : slots) {
                byte[] rawKey = RedisKeyConstants.slotStockKey(venueId, slot.getId())
                        .getBytes(StandardCharsets.UTF_8);
                byte[] rawVal = String.valueOf(slot.getAvailableStock())
                        .getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().setEx(rawKey, ttlSeconds, rawVal);
            }
            return null;
        });
    }

    public record GenerateResult(Long venueId, LocalDate date, int createdSlots, int totalSlots) {
    }

    public record ExactAvailableTableVO(
            Long tableId, String tableNo, String tableName, String tableType,
            List<Long> slotIds, List<String> bookingModes) {
    }

    public record TimeWindowRange(int startSlotIndex, int endSlotIndex, LocalTime startTime, LocalTime endTime) {
    }

    public record WindowAvailableTableVO(
            Long tableId, String tableNo, String tableName, String tableType, List<TimeWindowRange> availableRanges) {
    }

    public record TableTimelineVO(
            Long tableId, String tableNo, String tableName, String tableType,
            String bitmaskBinary, List<Boolean> occupiedSlots) {
    }

    public record SlotCellVO(
            Long slotId, Integer slotIndex, LocalTime startTime, LocalTime endTime,
            java.math.BigDecimal price, String bookingMode, Integer totalStock,
            Integer availableStock, String status, boolean bookedByMe, boolean waitlistedByMe) {
        public SlotCellVO(
                Long slotId, Integer slotIndex, LocalTime startTime, LocalTime endTime,
                java.math.BigDecimal price, String bookingMode, Integer totalStock,
                Integer availableStock, String status) {
            this(slotId, slotIndex, startTime, endTime, price, bookingMode, totalStock, availableStock, status, false, false);
        }
    }

    public record TableSlotRowVO(
            Long tableId, String tableNo, String tableName, String tableType,
            Integer totalStock, String bitmaskBinary28, List<SlotCellVO> slots) {
    }

    public record VenueSlotGridVO(
            Long venueId, LocalDate date, List<TableSlotRowVO> tables, TableSlotRowVO robotPool) {
    }
}
