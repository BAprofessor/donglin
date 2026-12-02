package com.donglin.tabletennis.matchplay;

import com.donglin.tabletennis.auth.RateLimit;
import com.donglin.tabletennis.auth.UserContext;
import com.donglin.tabletennis.common.ApiResponse;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 积分分级约球接口。
 *
 * @author donglin
 */
@Tag(name = "积分约球拼台")
@Validated
@RestController
@RequestMapping("/api/matchplay/rooms")
@RequiredArgsConstructor
public class MatchPlayController {

    private final MatchPlayService matchPlayService;

    @Operation(summary = "发起积分分级约球局（锁定球台并由发起人全额预付）")
    @RateLimit(scope = "match_create", windowSeconds = 10, maxRequests = 10)
    @PostMapping
    public ApiResponse<MatchPlayService.MatchRoomDetailVO> createRoom(
            @Valid @RequestBody CreateMatchRoomRequest req) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(matchPlayService.createMatchRoom(
                userId, req.getRequestId(), req.getVenueId(), req.getSlotIds(),
                req.getMinEloScore(), req.getMaxEloScore(), req.getTargetPlayers()));
    }

    @Operation(summary = "加入积分约球局（校验业余积分并并发条件成局）")
    @RateLimit(scope = "match_join", windowSeconds = 10, maxRequests = 15)
    @PostMapping("/{roomId}/join")
    public ApiResponse<MatchPlayService.MatchRoomDetailVO> joinRoom(@PathVariable @Positive Long roomId) {
        Long userId = UserContext.requireUser().getUserId();
        return ApiResponse.ok(matchPlayService.joinMatchRoom(userId, roomId));
    }

    @Operation(summary = "查询可加入的约球局列表（支持按积分区间筛选）")
    @GetMapping
    public ApiResponse<List<MatchPlayRoom>> listRooms(
            @RequestParam(required = false) @Positive Long venueId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Integer eloScore) {
        return ApiResponse.ok(matchPlayService.listMatchingRooms(venueId, date, eloScore));
    }

    @Operation(summary = "查询约球局详情与已报名球友")
    @GetMapping("/{roomId}")
    public ApiResponse<MatchPlayService.MatchRoomDetailVO> detail(@PathVariable @Positive Long roomId) {
        return ApiResponse.ok(matchPlayService.getRoomDetail(roomId));
    }

    @Data
    public static class CreateMatchRoomRequest {
        @NotBlank(message = "requestId 不能为空")
        private String requestId;
        @NotNull(message = "venueId 不能为空")
        private Long venueId;
        @NotEmpty(message = "slotIds 不能为空")
        private List<Long> slotIds;
        @Min(0)
        private int minEloScore = 0;
        @Min(0)
        private int maxEloScore = 3000;
        private int targetPlayers = 2;
    }
}
