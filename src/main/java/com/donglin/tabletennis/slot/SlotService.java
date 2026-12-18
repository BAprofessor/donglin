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
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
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

    @Transactional(rollbackFor = Exception.class)
    public GenerateResult generateDailySlots(Long venueId, LocalDate date, boolean markGoldenHoursHot) {
        if (venueMapper.selectById(venueId) == null) {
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
                .map(s -> s.getTableId() + "#" + s.getSlotIndex()).collect(Collectors.toSet());

        List<PingpongTableSlot> newlyCreatedSlots = new ArrayList<>();
        for (PingpongTable table : tables) {
            String resourceType = PingpongTable.TYPE_ROBOT.equals(table.getTableType())
                    ? PingpongTableSlot.RESOURCE_ROBOT : PingpongTableSlot.RESOURCE_TABLE;
            int totalStock = table.getTotalStock() == null ? 1 : table.getTotalStock();

            for (int idx = 0; idx < SlotBitmapMath.TOTAL_SLOTS_PER_DAY; idx++) {
                if (existingKeys.contains(table.getId() + "#" + idx)) {
                    continue;
                }
                PingpongTableSlot slot = new PingpongTableSlot();
                slot.setId(idGenerator.nextId());
                slot.setVenueId(venueId);
                slot.setTableId(table.getId());
                slot.setResourceType(resourceType);
                slot.setBookingDate(date);
                slot.setSlotIndex(idx);
                slot.setStartTime(SlotBitmapMath.slotIndexToStartTime(idx));
                slot.setEndTime(SlotBitmapMath.slotIndexToEndTime(idx));
                slot.setPrice(table.getBaseSlotPrice());
                slot.setBookingMode((markGoldenHoursHot && idx >= GOLDEN_HOUR_START_SLOT_INDEX)
                        ? PingpongTableSlot.MODE_HOT_ASYNC : PingpongTableSlot.MODE_NORMAL_SYNC);
                slot.setTotalStock(totalStock);
                slot.setAvailableStock(totalStock);
                slot.setStatus(PingpongTableSlot.STATUS_AVAILABLE);
                slot.setVersion(0);
                slotMapper.insert(slot);
                newlyCreatedSlots.add(slot);
            }
        }

        mqProducerService.runAfterCommit(() -> {
            slotBitmapService.rebuildVenueDateBitmaps(venueId, date);
            if (!newlyCreatedSlots.isEmpty()) {
                initHotRedisStocks(venueId, newlyCreatedSlots);
                slotMetaCacheService.cacheSlots(newlyCreatedSlots);
            }
        });
        return new GenerateResult(venueId, date, newlyCreatedSlots.size(), existingSlots.size() + newlyCreatedSlots.size());
    }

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
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, tableIdsOf(tables));
        List<PingpongTable> matchedTables = tables.stream()
                .filter(t -> SlotBitmapMath.isRangeFree(states.getOrDefault(t.getId(), 0), startSlot, slotCount))
                .toList();
        if (matchedTables.isEmpty()) {
            return List.of();
        }

        List<PingpongTableSlot> slots = slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, venueId)
                        .eq(PingpongTableSlot::getBookingDate, date)
                        .in(PingpongTableSlot::getTableId, tableIdsOf(matchedTables))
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
                        table.getId(), table.getTableNo(), table.getTableName(), table.getTableType(),
                        tableSlots.stream().map(PingpongTableSlot::getId).toList(),
                        tableSlots.stream().map(PingpongTableSlot::getBookingMode).toList()));
            }
        }
        return result;
    }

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
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, tableIdsOf(tables));

        List<WindowAvailableTableVO> results = new ArrayList<>(tables.size());
        for (PingpongTable table : tables) {
            List<Integer> freeStarts = SlotBitmapMath.findConsecutiveFreeStarts(
                    states.getOrDefault(table.getId(), 0), startIdx, endIdxExclusive, durationSlots);
            if (!freeStarts.isEmpty()) {
                List<TimeWindowRange> ranges = freeStarts.stream()
                        .map(s -> new TimeWindowRange(
                                s, s + durationSlots - 1,
                                SlotBitmapMath.slotIndexToStartTime(s),
                                SlotBitmapMath.slotIndexToEndTime(s + durationSlots - 1)))
                        .toList();
                results.add(new WindowAvailableTableVO(
                        table.getId(), table.getTableNo(), table.getTableName(), table.getTableType(), ranges));
            }
        }
        return results;
    }

    public List<TableTimelineVO> getVenueTimeline(Long venueId, LocalDate date) {
        List<PingpongTable> tables = loadCandidateTables(venueId, null);
        if (tables.isEmpty()) {
            return List.of();
        }
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, tableIdsOf(tables));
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

    public VenueSlotGridVO getVenueSlotGrid(Long venueId, LocalDate date, Long currentUserId) {
        List<PingpongTable> allTables = pingpongTableMapper.selectList(
                new LambdaQueryWrapper<PingpongTable>()
                        .eq(PingpongTable::getVenueId, venueId)
                        .eq(PingpongTable::getStatus, PingpongTable.STATUS_ACTIVE)
                        .orderByAsc(PingpongTable::getTableNo));
        List<PingpongTableSlot> daySlots = slotMapper.selectList(
                new LambdaQueryWrapper<PingpongTableSlot>()
                        .eq(PingpongTableSlot::getVenueId, venueId)
                        .eq(PingpongTableSlot::getBookingDate, date)
                        .orderByAsc(PingpongTableSlot::getSlotIndex));

        Set<Long> bookedSlotIds = Set.of();
        Set<Long> waitlistedSlotIds = Set.of();
        if (currentUserId != null && !daySlots.isEmpty()) {
            List<Long> activeBooked = orderItemMapper.findActiveSlotIdsByUserAndVenueDate(currentUserId, venueId, date);
            if (activeBooked != null && !activeBooked.isEmpty()) {
                bookedSlotIds = new HashSet<>(activeBooked);
            }
            List<WaitlistOrder> activeWaitlists = waitlistOrderMapper.selectList(
                    new LambdaQueryWrapper<WaitlistOrder>()
                            .eq(WaitlistOrder::getUserId, currentUserId)
                            .eq(WaitlistOrder::getStatus, WaitlistOrder.STATUS_WAITING)
                            .in(WaitlistOrder::getSlotId, daySlots.stream().map(PingpongTableSlot::getId).toList()));
            if (activeWaitlists != null && !activeWaitlists.isEmpty()) {
                waitlistedSlotIds = activeWaitlists.stream().map(WaitlistOrder::getSlotId).collect(Collectors.toSet());
            }
        }

        List<Long> courtIds = allTables.stream()
                .filter(t -> !PingpongTable.TYPE_ROBOT.equals(t.getTableType()))
                .map(PingpongTable::getId).toList();
        Map<Long, Integer> states = slotBitmapService.getTableStates(venueId, date, courtIds);
        return assembleSlotGrid(venueId, date, allTables, daySlots, states, bookedSlotIds, waitlistedSlotIds);
    }

    public static VenueSlotGridVO assembleSlotGrid(
            Long venueId, LocalDate date, List<PingpongTable> allTables, List<PingpongTableSlot> daySlots,
            Map<Long, Integer> states, Set<Long> bookedSlotIds, Set<Long> waitlistedSlotIds) {
        Map<Long, List<PingpongTableSlot>> slotMap = daySlots.stream()
                .collect(Collectors.groupingBy(PingpongTableSlot::getTableId));
        List<TableSlotRowVO> tableRows = new ArrayList<>();
        TableSlotRowVO robotRow = null;
        for (PingpongTable t : allTables) {
            List<SlotCellVO> cells = slotMap.getOrDefault(t.getId(), List.of()).stream()
                    .map(s -> new SlotCellVO(
                            s.getId(), s.getSlotIndex(), s.getStartTime(), s.getEndTime(),
                            s.getPrice(), s.getBookingMode(), s.getTotalStock(), s.getAvailableStock(), s.getStatus(),
                            bookedSlotIds.contains(s.getId()), waitlistedSlotIds.contains(s.getId())))
                    .toList();
            if (PingpongTable.TYPE_ROBOT.equals(t.getTableType())) {
                if (robotRow == null) {
                    robotRow = new TableSlotRowVO(t.getId(), t.getTableNo(), t.getTableName(), t.getTableType(),
                            t.getTotalStock(), null, cells);
                }
            } else {
                String binary = states == null ? null : String.format(
                        BITMAP_WIDTH_FORMAT, Integer.toBinaryString(states.getOrDefault(t.getId(), 0))).replace(' ', '0');
                tableRows.add(new TableSlotRowVO(t.getId(), t.getTableNo(), t.getTableName(), t.getTableType(),
                        t.getTotalStock(), binary, cells));
            }
        }
        return new VenueSlotGridVO(venueId, date, tableRows, robotRow);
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

    private static List<Long> tableIdsOf(List<PingpongTable> tables) {
        return tables.stream().map(PingpongTable::getId).toList();
    }

    private void initHotRedisStocks(Long venueId, List<PingpongTableSlot> slots) {
        long ttlSeconds = Duration.ofDays(REDIS_STOCK_TTL_DAYS).getSeconds();
        stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PingpongTableSlot slot : slots) {
                byte[] rawKey = RedisKeyConstants.slotStockKey(venueId, slot.getId()).getBytes(StandardCharsets.UTF_8);
                byte[] rawVal = String.valueOf(slot.getAvailableStock()).getBytes(StandardCharsets.UTF_8);
                connection.stringCommands().setEx(rawKey, ttlSeconds, rawVal);
            }
            return null;
        });
    }

    public record GenerateResult(Long venueId, LocalDate date, int createdSlots, int totalSlots) {}

    public record ExactAvailableTableVO(
            Long tableId, String tableNo, String tableName, String tableType,
            List<Long> slotIds, List<String> bookingModes) {}

    public record TimeWindowRange(int startSlotIndex, int endSlotIndex, LocalTime startTime, LocalTime endTime) {}

    public record WindowAvailableTableVO(
            Long tableId, String tableNo, String tableName, String tableType, List<TimeWindowRange> availableRanges) {}

    public record TableTimelineVO(
            Long tableId, String tableNo, String tableName, String tableType,
            String bitmaskBinary, List<Boolean> occupiedSlots) {}

    public record SlotCellVO(
            Long slotId, Integer slotIndex, LocalTime startTime, LocalTime endTime,
            BigDecimal price, String bookingMode, Integer totalStock,
            Integer availableStock, String status, boolean bookedByMe, boolean waitlistedByMe) {}

    public record TableSlotRowVO(
            Long tableId, String tableNo, String tableName, String tableType,
            Integer totalStock, String bitmaskBinary28, List<SlotCellVO> slots) {}

    public record VenueSlotGridVO(
            Long venueId, LocalDate date, List<TableSlotRowVO> tables, TableSlotRowVO robotPool) {}
}
