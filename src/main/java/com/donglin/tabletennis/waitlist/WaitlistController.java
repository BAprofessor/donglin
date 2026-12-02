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
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 热门球台候补排队接口。
 *
 * @author donglin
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
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(waitlistService.joinWaitlist(userId, req.getRequestId(), req.getSlotId()));
    }

    @Operation(summary = "取消候补排队并退还冻结金额")
    @PostMapping("/{waitlistId}/cancel")
    public ApiResponse<WaitlistOrder> cancel(@PathVariable @Positive Long waitlistId) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(waitlistService.cancelWaitlist(userId, waitlistId));
    }

    @Operation(summary = "查询我的候补单列表")
    @GetMapping("/my")
    public ApiResponse<List<WaitlistOrder>> myWaitlists() {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(waitlistService.listMyWaitlists(userId));
    }

    @Operation(summary = "查询我在指定时间槽候补队列中的实时位次")
    @GetMapping("/rank/{slotId}")
    public ApiResponse<WaitlistService.WaitlistRankVO> rank(@PathVariable @Positive Long slotId) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(waitlistService.getQueueRank(userId, slotId));
    }

    @Data
    public static class JoinWaitlistRequest {
        @NotBlank(message = "requestId 不能为空")
        private String requestId;
        @NotNull(message = "slotId 不能为空")
        private Long slotId;
    }
}
