package com.donglin.tabletennis.booking;

import com.donglin.tabletennis.auth.RateLimit;
import com.donglin.tabletennis.auth.UserContext;
import com.donglin.tabletennis.booking.entity.BookingOrder;
import com.donglin.tabletennis.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 球台连场预订接口（统一路由入口）。
 */
@Tag(name = "连场预订与订单")
@Validated
@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
public class BookingController {

    private final BookingRouterService bookingRouterService;
    private final BookingCoreService bookingCoreService;

    @Operation(summary = "提交连场预订（自动按 NORMAL_SYNC / HOT_ASYNC 路由，支持球台+发球机组合锁定）")
    @RateLimit(scope = "booking", windowSeconds = 10, maxRequests = 20)
    @PostMapping
    public ApiResponse<BookingRouterService.BookingSubmitResult> createBooking(
            @Valid @RequestBody CreateBookingRequest req) {
        return ApiResponse.ok(bookingRouterService.submitBooking(
                UserContext.requireUser().getUserId(), req.requestId(), req.venueId(), req.slotIds()));
    }

    @Operation(summary = "按 requestId 查询异步抢号或同步下单结果")
    @GetMapping("/status/{requestId}")
    public ApiResponse<BookingRouterService.BookingStatusResult> queryStatus(
            @PathVariable String requestId, @RequestParam(required = false) Long venueId) {
        return ApiResponse.ok(bookingRouterService.queryBookingStatus(
                venueId, requestId, UserContext.requireUser().getUserId()));
    }

    @Operation(summary = "查询我的订单列表")
    @GetMapping("/my")
    public ApiResponse<List<BookingOrder>> myOrders() {
        return ApiResponse.ok(bookingRouterService.listMyOrders(UserContext.requireUser().getUserId()));
    }

    @Operation(summary = "查询订单详情及连场时段明细")
    @GetMapping("/{orderId}")
    public ApiResponse<BookingRouterService.BookingDetailVO> detail(@PathVariable @Positive Long orderId) {
        return ApiResponse.ok(bookingRouterService.getOrderDetail(orderId, UserContext.requireUser().getUserId()));
    }

    @Operation(summary = "支付预订订单")
    @PostMapping("/{orderId}/pay")
    public ApiResponse<BookingOrder> pay(@PathVariable @Positive Long orderId) {
        return ApiResponse.ok(bookingCoreService.payOrder(orderId, UserContext.requireUser().getUserId()));
    }

    @Operation(summary = "取消/退订订单（触发 SLOT_RELEASED 顺序消息给候补队列）")
    @PostMapping("/{orderId}/cancel")
    public ApiResponse<BookingOrder> cancel(@PathVariable @Positive Long orderId) {
        return ApiResponse.ok(bookingCoreService.cancelOrder(orderId, UserContext.requireUser().getUserId()));
    }

    public record CreateBookingRequest(
            @NotBlank(message = "requestId 不能为空") String requestId,
            @NotNull(message = "venueId 不能为空") Long venueId,
            @NotEmpty(message = "slotIds 不能为空") List<Long> slotIds) {}
}
