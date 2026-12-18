package com.donglin.tabletennis.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.auth.vo.UserProfileVO;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.booking.entity.BookingOrderItem;
import com.donglin.tabletennis.booking.mapper.BookingOrderItemMapper;
import com.donglin.tabletennis.booking.mapper.BookingOrderMapper;
import com.donglin.tabletennis.cache.SlotMetaCacheService;
import com.donglin.tabletennis.cache.StockLuaService;
import com.donglin.tabletennis.cache.VenueCacheService;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayRoomMapper;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.slot.SlotBitmapService;
import com.donglin.tabletennis.slot.SlotService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.slot.mapper.PingpongTableSlotMapper;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.mapper.PingpongTableMapper;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 球馆管理员工作台核心业务服务：运营概览、订单管控、球桌与时段调控、球友管理。
 */
@Service
@RequiredArgsConstructor
public class AdminService {

    private static final int ADMIN_ORDER_FETCH_LIMIT = 300;
    private static final Set<String> ACTIVE_ORDER_STATUSES = Set.of(
            BookingOrder.STATUS_BOOKED, BookingOrder.STATUS_MATCHING_PAID, BookingOrder.STATUS_PENDING_PAYMENT);
    private static final Set<String> REVENUE_ORDER_STATUSES = Set.of(
            BookingOrder.STATUS_BOOKED, BookingOrder.STATUS_MATCHING_PAID, BookingOrder.STATUS_COMPLETED);
    private static final Set<String> VALID_TABLE_TYPES = Set.of(
            PingpongTable.TYPE_VIP_RAINBOW, PingpongTable.TYPE_NORMAL_TRAIN, PingpongTable.TYPE_ROBOT);

    private final BookingOrderMapper orderMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final PingpongTableMapper tableMapper;
    private final PingpongTableSlotMapper slotMapper;
    private final SysUserMapper userMapper;
    private final WaitlistOrderMapper waitlistMapper;
    private final MatchPlayRoomMapper roomMapper;
    private final VenueCacheService venueCacheService;
    private final SlotMetaCacheService slotMetaCacheService;
    private final SlotBitmapService slotBitmapService;
    private final StockLuaService stockLuaService;
    private final MqProducerService mqProducerService;

    public DashboardVO getDashboard(Long venueId, LocalDate targetDate) {
        LocalDate statDate = targetDate == null ? LocalDate.now().plusDays(1) : targetDate;
        List<BookingOrder> allOrders = orderMapper.selectList(
                new LambdaQueryWrapper<BookingOrder>().eq(BookingOrder::getVenueId, venueId));
        LocalDate today = LocalDate.now();

        long todayOrders = allOrders.stream()
                .filter(o -> o.getCreateTime() != null && o.getCreateTime().toLocalDate().equals(today)).count();
        long activeBookings = allOrders.stream().filter(o -> ACTIVE_ORDER_STATUSES.contains(o.getStatus())).count();
        BigDecimal totalRevenue = allOrders.stream()
                .filter(o -> REVENUE_ORDER_STATUSES.contains(o.getStatus()))
                .map(BookingOrder::getTotalAmount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);

        Set<Long> hotOrderIds = findHotOrderIds(allOrders.stream().map(BookingOrder::getId).toList());
        long hotOrders = allOrders.stream().filter(o -> hotOrderIds.contains(o.getId())).count();

        List<PingpongTable> tables = tableMapper.selectList(
                new LambdaQueryWrapper<PingpongTable>().eq(PingpongTable::getVenueId, venueId));
        long activeTables = tables.stream()
                .filter(t -> !PingpongTable.TYPE_ROBOT.equals(t.getTableType())
                        && PingpongTable.STATUS_ACTIVE.equals(t.getStatus())).count();
        long maintenanceTables = tables.stream()
                .filter(t -> !PingpongTable.TYPE_ROBOT.equals(t.getTableType())
                        && PingpongTable.STATUS_MAINTENANCE.equals(t.getStatus())).count();

        long waitingCount = zeroIfNull(waitlistMapper.selectCount(new LambdaQueryWrapper<WaitlistOrder>()
                .eq(WaitlistOrder::getVenueId, venueId).eq(WaitlistOrder::getStatus, WaitlistOrder.STATUS_WAITING)));
        long matchingRooms = zeroIfNull(roomMapper.selectCount(new LambdaQueryWrapper<MatchPlayRoom>()
                .eq(MatchPlayRoom::getVenueId, venueId).eq(MatchPlayRoom::getStatus, MatchPlayRoom.STATUS_MATCHING)));
        long totalUsers = zeroIfNull(userMapper.selectCount(
                new LambdaQueryWrapper<SysUser>().ne(SysUser::getRole, SysUser.ROLE_ADMIN)));

        List<PingpongTableSlot> dayTableSlots = slotMapper.selectList(new LambdaQueryWrapper<PingpongTableSlot>()
                .eq(PingpongTableSlot::getVenueId, venueId)
                .eq(PingpongTableSlot::getBookingDate, statDate)
                .eq(PingpongTableSlot::getResourceType, PingpongTableSlot.RESOURCE_TABLE));
        int dayOccupied = (int) dayTableSlots.stream().filter(AdminService::isSlotOutOfStock).count();
        int dayHot = (int) dayTableSlots.stream()
                .filter(s -> PingpongTableSlot.MODE_HOT_ASYNC.equals(s.getBookingMode())).count();
        int dayHotOccupied = (int) dayTableSlots.stream()
                .filter(s -> PingpongTableSlot.MODE_HOT_ASYNC.equals(s.getBookingMode()) && isSlotOutOfStock(s)).count();

        return new DashboardVO(statDate, allOrders.size(), todayOrders, activeBookings, hotOrders, totalRevenue,
                activeTables, maintenanceTables, waitingCount, matchingRooms, totalUsers,
                dayTableSlots.size(), dayOccupied, dayHot, dayHotOccupied);
    }

    public List<AdminOrderVO> listOrders(String status, String orderType, Boolean hotOnly, String keyword) {
        LambdaQueryWrapper<BookingOrder> wrapper = new LambdaQueryWrapper<BookingOrder>()
                .orderByDesc(BookingOrder::getCreateTime).last("LIMIT " + ADMIN_ORDER_FETCH_LIMIT);
        if (StringUtils.hasText(status)) {
            wrapper.eq(BookingOrder::getStatus, status.trim());
        }
        if (StringUtils.hasText(orderType)) {
            wrapper.eq(BookingOrder::getOrderType, orderType.trim());
        }
        List<BookingOrder> orders = orderMapper.selectList(wrapper);
        if (orders.isEmpty()) {
            return List.of();
        }

        List<Long> orderIds = orders.stream().map(BookingOrder::getId).toList();
        Map<Long, SysUser> userMap = userMapper.selectBatchIds(
                orders.stream().map(BookingOrder::getUserId).distinct().toList()).stream()
                .collect(Collectors.toMap(SysUser::getId, u -> u));
        List<BookingOrderItem> items = orderItemMapper.selectList(new LambdaQueryWrapper<BookingOrderItem>()
                .in(BookingOrderItem::getOrderId, orderIds).orderByAsc(BookingOrderItem::getSlotIndex));
        Map<Long, List<BookingOrderItem>> itemMap = items.stream()
                .collect(Collectors.groupingBy(BookingOrderItem::getOrderId));
        Map<Long, PingpongTableSlot> slotMap = loadSlotMap(items);
        Map<Long, PingpongTable> tableMap = loadTableMap(items);

        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : null;
        List<AdminOrderVO> result = new ArrayList<>(orders.size());
        for (BookingOrder order : orders) {
            List<BookingOrderItem> orderItems = itemMap.getOrDefault(order.getId(), List.of());
            boolean isHot = orderItems.stream().anyMatch(item -> {
                PingpongTableSlot s = slotMap.get(item.getSlotId());
                return s != null && PingpongTableSlot.MODE_HOT_ASYNC.equals(s.getBookingMode());
            });
            if (Boolean.TRUE.equals(hotOnly) && !isHot) {
                continue;
            }
            SysUser user = userMap.get(order.getUserId());
            String username = user != null ? user.getUsername() : "-";
            String nickname = user != null ? user.getNickname() : "未知球友";
            String phone = user != null ? user.getPhone() : "-";
            String summary = buildSlotSummary(orderItems, slotMap, tableMap);
            if (kw != null && !containsIgnoreCase(order.getOrderNo(), kw)
                    && !containsIgnoreCase(username, kw) && !containsIgnoreCase(nickname, kw)
                    && !containsIgnoreCase(phone, kw) && !containsIgnoreCase(summary, kw)) {
                continue;
            }
            result.add(new AdminOrderVO(
                    order.getId(), order.getOrderNo(), order.getUserId(), username, nickname, phone,
                    order.getOrderType(), order.getSlotCount(), order.getTotalAmount(),
                    order.getStatus(), isHot, summary, order.getExpireTime(), order.getCreateTime()));
        }
        return result;
    }

    public AdminOrderDetailVO getOrderDetail(Long orderId) {
        BookingOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        SysUser user = userMapper.selectById(order.getUserId());
        List<BookingOrderItem> items = orderItemMapper.selectList(new LambdaQueryWrapper<BookingOrderItem>()
                .eq(BookingOrderItem::getOrderId, orderId).orderByAsc(BookingOrderItem::getSlotIndex));
        Map<Long, PingpongTableSlot> slotMap = loadSlotMap(items);
        Map<Long, PingpongTable> tableMap = loadTableMap(items);

        List<AdminOrderItemVO> itemVos = items.stream().map(item -> {
            PingpongTable table = tableMap.get(item.getTableId());
            PingpongTableSlot slot = slotMap.get(item.getSlotId());
            return new AdminOrderItemVO(
                    item.getSlotId(), item.getTableId(),
                    table != null ? table.getTableName() : (item.getTableId() + "号台"),
                    item.getBookingDate(), item.getSlotIndex(),
                    slot != null ? slot.getStartTime() : null,
                    slot != null ? slot.getEndTime() : null,
                    slot != null ? slot.getBookingMode() : PingpongTableSlot.MODE_NORMAL_SYNC,
                    item.getPrice(), item.getItemStatus());
        }).toList();
        return new AdminOrderDetailVO(
                order, user != null ? user.getNickname() : "未知球友", user != null ? user.getPhone() : "-", itemVos);
    }

    public List<AdminTableVO> listTables(Long venueId, LocalDate targetDate) {
        LocalDate date = targetDate == null ? LocalDate.now().plusDays(1) : targetDate;
        List<PingpongTable> tables = tableMapper.selectList(new LambdaQueryWrapper<PingpongTable>()
                .eq(PingpongTable::getVenueId, venueId).orderByAsc(PingpongTable::getTableNo));
        Map<Long, List<PingpongTableSlot>> slotMap = slotMapper.selectList(new LambdaQueryWrapper<PingpongTableSlot>()
                .eq(PingpongTableSlot::getVenueId, venueId).eq(PingpongTableSlot::getBookingDate, date))
                .stream().collect(Collectors.groupingBy(PingpongTableSlot::getTableId));

        return tables.stream().map(t -> {
            List<PingpongTableSlot> list = slotMap.getOrDefault(t.getId(), List.of());
            int available = (int) list.stream()
                    .filter(s -> PingpongTableSlot.STATUS_AVAILABLE.equals(s.getStatus()) && !isSlotOutOfStock(s)).count();
            int locked = (int) list.stream()
                    .filter(s -> PingpongTableSlot.STATUS_LOCKED.equals(s.getStatus())
                            || (PingpongTableSlot.STATUS_AVAILABLE.equals(s.getStatus())
                            && (s.getAvailableStock() == null || s.getAvailableStock() < s.getTotalStock()))).count();
            int offline = (int) list.stream()
                    .filter(s -> PingpongTableSlot.STATUS_OFFLINE.equals(s.getStatus())).count();
            return new AdminTableVO(t.getId(), t.getVenueId(), t.getTableNo(), t.getTableName(), t.getTableType(),
                    t.getBaseSlotPrice(), t.getTotalStock(), t.getStatus(), list.size(), available, locked, offline);
        }).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public PingpongTable updateTable(
            Long tableId, String tableName, String tableType, BigDecimal baseSlotPrice,
            Integer totalStock, String status) {
        PingpongTable table = tableMapper.selectById(tableId);
        if (table == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "球桌不存在");
        }
        if (StringUtils.hasText(tableName)) {
            table.setTableName(tableName.trim());
        }
        if (StringUtils.hasText(tableType)) {
            if (!VALID_TABLE_TYPES.contains(tableType)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "无效的球台类型");
            }
            table.setTableType(tableType);
        }
        if (baseSlotPrice != null) {
            if (baseSlotPrice.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "单槽价格必须大于 0");
            }
            table.setBaseSlotPrice(baseSlotPrice);
        }
        if (totalStock != null) {
            if (totalStock < 1) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "资源总库存不能小于 1");
            }
            table.setTotalStock(totalStock);
        }
        if (StringUtils.hasText(status)) {
            if (!PingpongTable.STATUS_ACTIVE.equals(status) && !PingpongTable.STATUS_MAINTENANCE.equals(status)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "无效的球桌状态");
            }
            table.setStatus(status);
        }
        tableMapper.updateById(table);
        mqProducerService.runAfterCommit(() -> venueCacheService.evictVenueDetail(table.getVenueId()));
        return tableMapper.selectById(tableId);
    }

    public SlotService.VenueSlotGridVO getAdminSlotGrid(Long venueId, LocalDate date) {
        List<PingpongTable> allTables = tableMapper.selectList(new LambdaQueryWrapper<PingpongTable>()
                .eq(PingpongTable::getVenueId, venueId).orderByAsc(PingpongTable::getTableNo));
        List<PingpongTableSlot> daySlots = slotMapper.selectList(new LambdaQueryWrapper<PingpongTableSlot>()
                .eq(PingpongTableSlot::getVenueId, venueId)
                .eq(PingpongTableSlot::getBookingDate, date)
                .orderByAsc(PingpongTableSlot::getSlotIndex));
        return SlotService.assembleSlotGrid(venueId, date, allTables, daySlots, null, Set.of(), Set.of());
    }

    @Transactional(rollbackFor = Exception.class)
    public PingpongTableSlot updateSlot(Long slotId, String bookingMode, String status) {
        PingpongTableSlot slot = slotMapper.selectById(slotId);
        if (slot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "时间槽不存在");
        }
        if (StringUtils.hasText(bookingMode)) {
            if (!PingpongTableSlot.MODE_NORMAL_SYNC.equals(bookingMode)
                    && !PingpongTableSlot.MODE_HOT_ASYNC.equals(bookingMode)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "无效的时段模式");
            }
            slot.setBookingMode(bookingMode);
        }
        if (StringUtils.hasText(status)) {
            if (PingpongTableSlot.STATUS_OFFLINE.equals(status)) {
                slot.setStatus(PingpongTableSlot.STATUS_OFFLINE);
                slot.setAvailableStock(0);
            } else if (PingpongTableSlot.STATUS_AVAILABLE.equals(status)) {
                long locked = zeroIfNull(orderItemMapper.selectCount(new LambdaQueryWrapper<BookingOrderItem>()
                        .eq(BookingOrderItem::getSlotId, slotId)
                        .eq(BookingOrderItem::getItemStatus, BookingOrderItem.ITEM_LOCKED)));
                int remain = Math.max(0, (slot.getTotalStock() == null ? 1 : slot.getTotalStock()) - (int) locked);
                if (remain == 0) {
                    throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "该时段已被订单占用，请先取消关联订单");
                }
                slot.setStatus(PingpongTableSlot.STATUS_AVAILABLE);
                slot.setAvailableStock(remain);
            } else {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "仅支持切换为 AVAILABLE 或 OFFLINE");
            }
        }

        slotMapper.updateById(slot);
        PingpongTableSlot updated = slotMapper.selectById(slotId);
        mqProducerService.runAfterCommit(() -> {
            stockLuaService.syncSlotStock(
                    updated.getVenueId(), updated.getId(),
                    updated.getAvailableStock() == null ? 0 : updated.getAvailableStock());
            slotMetaCacheService.cacheSlot(updated);
            if (PingpongTableSlot.RESOURCE_TABLE.equals(updated.getResourceType())) {
                boolean occupied = !PingpongTableSlot.STATUS_AVAILABLE.equals(updated.getStatus())
                        || isSlotOutOfStock(updated);
                slotBitmapService.setSlotOccupied(
                        updated.getVenueId(), updated.getBookingDate(),
                        updated.getTableId(), updated.getSlotIndex(), occupied);
            }
        });
        return updated;
    }

    public List<UserProfileVO> listUsers(String keyword) {
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : null;
        return userMapper.selectList(new LambdaQueryWrapper<SysUser>().orderByAsc(SysUser::getId)).stream()
                .filter(u -> kw == null || containsIgnoreCase(u.getUsername(), kw)
                        || containsIgnoreCase(u.getNickname(), kw) || containsIgnoreCase(u.getPhone(), kw))
                .map(UserProfileVO::from).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO updateUser(
            Long userId, Long operatorId, String status, BigDecimal rechargeAmount, Integer eloScore) {
        SysUser user = requireUser(userId);
        if (StringUtils.hasText(status)) {
            if (!SysUser.STATUS_ACTIVE.equals(status) && !SysUser.STATUS_DISABLED.equals(status)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "无效的用户状态");
            }
            if (Objects.equals(userId, operatorId) && SysUser.STATUS_DISABLED.equals(status)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "不能停用当前正在登录的管理员账号");
            }
            user.setStatus(status);
        }
        if (rechargeAmount != null && rechargeAmount.compareTo(BigDecimal.ZERO) > 0) {
            user.setBalance((user.getBalance() == null ? BigDecimal.ZERO : user.getBalance()).add(rechargeAmount));
        }
        if (eloScore != null) {
            if (eloScore < 0 || eloScore > 4000) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "积分范围需在 0~4000 之间");
            }
            user.setEloScore(eloScore);
        }
        userMapper.updateById(user);
        return UserProfileVO.from(userMapper.selectById(userId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteUser(Long userId, Long operatorId) {
        SysUser user = requireUser(userId);
        if (Objects.equals(userId, operatorId)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不能删除当前正在登录的管理员账号");
        }
        if (SysUser.ROLE_ADMIN.equals(user.getRole())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不允许删除管理员账号");
        }
        if (zeroIfNull(orderMapper.selectCount(new LambdaQueryWrapper<BookingOrder>()
                .eq(BookingOrder::getUserId, userId).in(BookingOrder::getStatus, ACTIVE_ORDER_STATUSES))) > 0) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "该球友存在未完成的订单，请先退单后再删除");
        }
        if (zeroIfNull(waitlistMapper.selectCount(new LambdaQueryWrapper<WaitlistOrder>()
                .eq(WaitlistOrder::getUserId, userId).eq(WaitlistOrder::getStatus, WaitlistOrder.STATUS_WAITING))) > 0) {
            throw new BusinessException(ErrorCode.ORDER_STATE_INVALID, "该球友存在排队中的候补单，请先取消后再删除");
        }
        userMapper.deleteById(userId);
    }

    private SysUser requireUser(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    private Map<Long, PingpongTableSlot> loadSlotMap(Collection<BookingOrderItem> items) {
        Set<Long> ids = items.stream().map(BookingOrderItem::getSlotId).collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : slotMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(PingpongTableSlot::getId, s -> s));
    }

    private Map<Long, PingpongTable> loadTableMap(Collection<BookingOrderItem> items) {
        Set<Long> ids = items.stream().map(BookingOrderItem::getTableId).collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : tableMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(PingpongTable::getId, t -> t));
    }

    private Set<Long> findHotOrderIds(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Set.of();
        }
        List<BookingOrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<BookingOrderItem>().in(BookingOrderItem::getOrderId, orderIds));
        if (items.isEmpty()) {
            return Set.of();
        }
        Set<Long> hotSlotIds = loadSlotMap(items).values().stream()
                .filter(s -> PingpongTableSlot.MODE_HOT_ASYNC.equals(s.getBookingMode()))
                .map(PingpongTableSlot::getId).collect(Collectors.toSet());
        return items.stream().filter(i -> hotSlotIds.contains(i.getSlotId()))
                .map(BookingOrderItem::getOrderId).collect(Collectors.toSet());
    }

    private static String buildSlotSummary(
            List<BookingOrderItem> items, Map<Long, PingpongTableSlot> slotMap, Map<Long, PingpongTable> tableMap) {
        if (items == null || items.isEmpty()) {
            return "-";
        }
        BookingOrderItem first = items.get(0);
        PingpongTable table = tableMap.get(first.getTableId());
        PingpongTableSlot firstSlot = slotMap.get(first.getSlotId());
        PingpongTableSlot lastSlot = slotMap.get(items.get(items.size() - 1).getSlotId());
        String tableName = table != null ? table.getTableName() : (first.getTableId() + "号台");
        String dateStr = first.getBookingDate() != null ? first.getBookingDate().toString() : "";
        String startStr = firstSlot != null && firstSlot.getStartTime() != null
                ? firstSlot.getStartTime().toString().substring(0, 5) : "";
        String endStr = lastSlot != null && lastSlot.getEndTime() != null
                ? lastSlot.getEndTime().toString().substring(0, 5) : "";
        if (!startStr.isEmpty() && !endStr.isEmpty() && items.size() <= 4) {
            return tableName + " · " + dateStr + " " + startStr + "-" + endStr;
        }
        return tableName + " · " + dateStr + " (" + items.size() + "个时段)";
    }

    private static boolean isSlotOutOfStock(PingpongTableSlot s) {
        return s.getAvailableStock() == null || s.getAvailableStock() <= 0;
    }

    private static long zeroIfNull(Long v) {
        return v == null ? 0L : v;
    }

    private static boolean containsIgnoreCase(String text, String lowerKeyword) {
        return text != null && text.toLowerCase().contains(lowerKeyword);
    }

    public record DashboardVO(
            LocalDate statDate, long totalOrders, long todayOrders, long activeBookings, long hotOrders,
            BigDecimal totalRevenue, long activeTables, long maintenanceTables, long waitingCount,
            long matchingRooms, long totalUsers, int dayTotalSlots, int dayOccupiedSlots,
            int dayHotSlots, int dayHotOccupiedSlots) {}

    public record AdminOrderVO(
            Long id, String orderNo, Long userId, String username, String nickname, String phone,
            String orderType, Integer slotCount, BigDecimal totalAmount, String status,
            boolean hotOrder, String slotSummary, LocalDateTime expireTime, LocalDateTime createTime) {}

    public record AdminOrderItemVO(
            Long slotId, Long tableId, String tableName, LocalDate bookingDate, Integer slotIndex,
            LocalTime startTime, LocalTime endTime, String bookingMode, BigDecimal price, String itemStatus) {}

    public record AdminOrderDetailVO(
            BookingOrder order, String customerNickname, String customerPhone, List<AdminOrderItemVO> items) {}

    public record AdminTableVO(
            Long id, Long venueId, String tableNo, String tableName, String tableType,
            BigDecimal baseSlotPrice, Integer totalStock, String status,
            int dayTotalSlots, int dayAvailableSlots, int dayLockedSlots, int dayOfflineSlots) {}
}
