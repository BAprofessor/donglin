package com.donglin.tabletennis.admin;

import com.donglin.tabletennis.auth.UserContext;
import com.donglin.tabletennis.auth.vo.UserProfileVO;
import com.donglin.tabletennis.booking.BookingCoreService;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.common.ApiResponse;
import com.donglin.tabletennis.slot.SlotService;
import com.donglin.tabletennis.slot.entity.PingpongTableSlot;
import com.donglin.tabletennis.venue.entity.PingpongTable;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 球馆管理员后台接口（统一由 AdminInterceptor 校验 ADMIN 角色）。
 *
 * @author donglin
 */
@Tag(name = "管理员工作台")
@Validated
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;
    private final BookingCoreService bookingCoreService;
    private final SlotService slotService;

    @Operation(summary = "运营总览指标")
    @GetMapping("/dashboard")
    public ApiResponse<AdminService.DashboardVO> dashboard(
            @RequestParam(defaultValue = "1") @Positive Long venueId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(adminService.getDashboard(venueId, date));
    }

    @Operation(summary = "查询全量订单与热门订单")
    @GetMapping("/orders")
    public ApiResponse<List<AdminService.AdminOrderVO>> listOrders(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String orderType,
            @RequestParam(required = false) Boolean hotOnly,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(adminService.listOrders(status, orderType, hotOnly, keyword));
    }

    @Operation(summary = "查看订单详情")
    @GetMapping("/orders/{orderId}")
    public ApiResponse<AdminService.AdminOrderDetailVO> orderDetail(@PathVariable @Positive Long orderId) {
        return ApiResponse.ok(adminService.getOrderDetail(orderId));
    }

    @Operation(summary = "管理员代客取消订单并全额退款")
    @PostMapping("/orders/{orderId}/cancel")
    public ApiResponse<BookingOrder> cancelOrder(@PathVariable @Positive Long orderId) {
        return ApiResponse.ok(bookingCoreService.cancelOrderByAdmin(orderId));
    }

    @Operation(summary = "查询全部球桌及资源状态")
    @GetMapping("/tables")
    public ApiResponse<List<AdminService.AdminTableVO>> listTables(
            @RequestParam(defaultValue = "1") @Positive Long venueId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(adminService.listTables(venueId, date));
    }

    @Operation(summary = "更新球桌名称、类型、价格与维护状态")
    @PutMapping("/tables/{tableId}")
    public ApiResponse<PingpongTable> updateTable(
            @PathVariable @Positive Long tableId,
            @Valid @RequestBody UpdateTableRequest req) {
        return ApiResponse.ok(adminService.updateTable(
                tableId, req.getTableName(), req.getTableType(),
                req.getBaseSlotPrice(), req.getTotalStock(), req.getStatus()));
    }

    @Operation(summary = "生成指定日期全天号源")
    @PostMapping("/slots/generate")
    public ApiResponse<SlotService.GenerateResult> generateSlots(
            @RequestParam(defaultValue = "1") @Positive Long venueId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "true") boolean markGoldenHoursHot) {
        return ApiResponse.ok(slotService.generateDailySlots(venueId, date, markGoldenHoursHot));
    }

    @Operation(summary = "查询管理员视角的全馆球桌时间槽网格")
    @GetMapping("/slots/grid")
    public ApiResponse<SlotService.VenueSlotGridVO> adminSlotGrid(
            @RequestParam(defaultValue = "1") @Positive Long venueId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(adminService.getAdminSlotGrid(venueId, date));
    }

    @Operation(summary = "调控单个时间槽的热门模式或上下架状态")
    @PutMapping("/slots/{slotId}")
    public ApiResponse<PingpongTableSlot> updateSlot(
            @PathVariable @Positive Long slotId,
            @RequestBody UpdateSlotRequest req) {
        return ApiResponse.ok(adminService.updateSlot(slotId, req.getBookingMode(), req.getStatus()));
    }

    @Operation(summary = "查询球友用户列表")
    @GetMapping("/users")
    public ApiResponse<List<UserProfileVO>> listUsers(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(adminService.listUsers(keyword));
    }

    @Operation(summary = "更新用户状态、余额充值或积分调整")
    @PutMapping("/users/{userId}")
    public ApiResponse<UserProfileVO> updateUser(
            @PathVariable @Positive Long userId,
            @RequestBody UpdateUserRequest req) {
        Long operatorId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(adminService.updateUser(
                userId, operatorId, req.getStatus(), req.getRechargeAmount(), req.getEloScore()));
    }

    @Operation(summary = "删除普通球友账号")
    @DeleteMapping("/users/{userId}")
    public ApiResponse<Void> deleteUser(@PathVariable @Positive Long userId) {
        Long operatorId = UserContext.requireUser().getUserId();
        adminService.deleteUser(userId, operatorId);
        return ApiResponse.ok();
    }

    @Data
    public static class UpdateTableRequest {
        private String tableName;
        private String tableType;
        private BigDecimal baseSlotPrice;
        private Integer totalStock;
        private String status;
    }

    @Data
    public static class UpdateSlotRequest {
        private String bookingMode;
        private String status;
    }

    @Data
    public static class UpdateUserRequest {
        private String status;
        private BigDecimal rechargeAmount;
        private Integer eloScore;
    }
}
