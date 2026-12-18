package com.donglin.tabletennis.waitlist;

import com.donglin.tabletennis.auth.RateLimit;
import com.donglin.tabletennis.auth.UserContext;
import com.donglin.tabletennis.common.ApiResponse;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 热门球台候补排队接口。
 */
@Tag(name = "候补排队与自动递补")
@Validated
@RestController
@RequestMapping("/api/waitlist")
@RequiredArgsConstructor
public class WaitlistController {

    private final WaitlistService waitlistService;

    @Operation(summary = "加入热门时段候补队列（冻结额度并按守约信用分+时间入ZSet）")
    @RateLimit(scope = "waitlist", windowSeconds = 10, maxRequests = 15)
    @PostMapping
    public ApiResponse<WaitlistService.WaitlistJoinResult> join(@Valid @RequestBody JoinWaitlistRequest req) {
        return ApiResponse.ok(waitlistService.joinWaitlist(
                UserContext.requireUser().getUserId(), req.requestId(), req.slotId()));
    }

    @Operation(summary = "取消候补排队并退还冻结金额")
    @PostMapping("/{waitlistId}/cancel")
    public ApiResponse<WaitlistOrder> cancel(@PathVariable @Positive Long waitlistId) {
        return ApiResponse.ok(waitlistService.cancelWaitlist(UserContext.requireUser().getUserId(), waitlistId));
    }

    @Operation(summary = "查询我的候补单列表")
    @GetMapping("/my")
    public ApiResponse<List<WaitlistOrder>> myWaitlists() {
        return ApiResponse.ok(waitlistService.listMyWaitlists(UserContext.requireUser().getUserId()));
    }

    @Operation(summary = "查询我在指定时间槽候补队列中的实时位次")
    @GetMapping("/rank/{slotId}")
    public ApiResponse<WaitlistService.WaitlistRankVO> rank(@PathVariable @Positive Long slotId) {
        return ApiResponse.ok(waitlistService.getQueueRank(UserContext.requireUser().getUserId(), slotId));
    }

    public record JoinWaitlistRequest(
            @NotBlank(message = "requestId 不能为空") String requestId,
            @NotNull(message = "slotId 不能为空") Long slotId) {}
}
