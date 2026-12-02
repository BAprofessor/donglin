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
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 球台连场预订接口（统一路由入口）。
 *
 * @author donglin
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
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(bookingRouterService.submitBooking(
                userId, req.getRequestId(), req.getVenueId(), req.getSlotIds()));
    }

    @Operation(summary = "按 requestId 查询异步抢号或同步下单结果")
    @GetMapping("/status/{requestId}")
    public ApiResponse<BookingRouterService.BookingStatusResult> queryStatus(
            @PathVariable String requestId,
            @RequestParam(required = false) Long venueId) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(bookingRouterService.queryBookingStatus(venueId, requestId, userId));
    }

    @Operation(summary = "查询我的订单列表")
    @GetMapping("/my")
    public ApiResponse<List<BookingOrder>> myOrders() {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(bookingRouterService.listMyOrders(userId));
    }

    @Operation(summary = "查询订单详情及连场时段明细")
    @GetMapping("/{orderId}")
    public ApiResponse<BookingRouterService.BookingDetailVO> detail(@PathVariable @Positive Long orderId) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(bookingRouterService.getOrderDetail(orderId, userId));
    }

    @Operation(summary = "支付预订订单")
    @PostMapping("/{orderId}/pay")
    public ApiResponse<BookingOrder> pay(@PathVariable @Positive Long orderId) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(bookingCoreService.payOrder(orderId, userId));
    }

    @Operation(summary = "取消/退订订单（触发 SLOT_RELEASED 顺序消息给候补队列）")
    @PostMapping("/{orderId}/cancel")
    public ApiResponse<BookingOrder> cancel(@PathVariable @Positive Long orderId) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(bookingCoreService.cancelOrder(orderId, userId));
    }

    @Data
    public static class CreateBookingRequest {
        @NotBlank(message = "requestId 不能为空")
        private String requestId;
        @NotNull(message = "venueId 不能为空")
        private Long venueId;
        @NotEmpty(message = "slotIds 不能为空")
        private List<Long> slotIds;
    }
}
