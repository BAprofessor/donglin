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
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/**
 * 积分分级约球接口。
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
        return ApiResponse.ok(matchPlayService.createMatchRoom(
                UserContext.requireUser().getUserId(), req.requestId(), req.venueId(), req.slotIds(),
                req.minEloScore(), req.maxEloScore(), req.targetPlayers()));
    }

    @Operation(summary = "加入积分约球局（校验业余积分并并发条件成局）")
    @RateLimit(scope = "match_join", windowSeconds = 10, maxRequests = 15)
    @PostMapping("/{roomId}/join")
    public ApiResponse<MatchPlayService.MatchRoomDetailVO> joinRoom(@PathVariable @Positive Long roomId) {
        return ApiResponse.ok(matchPlayService.joinMatchRoom(UserContext.requireUser().getUserId(), roomId));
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

    public record CreateMatchRoomRequest(
            @NotBlank(message = "requestId 不能为空") String requestId,
            @NotNull(message = "venueId 不能为空") Long venueId,
            @NotEmpty(message = "slotIds 不能为空") List<Long> slotIds,
            @Min(0) Integer minEloScore,
            @Min(0) Integer maxEloScore,
            Integer targetPlayers) {
        public CreateMatchRoomRequest {
            minEloScore = minEloScore == null ? 0 : minEloScore;
            maxEloScore = maxEloScore == null ? 3000 : maxEloScore;
            targetPlayers = targetPlayers == null ? 2 : targetPlayers;
        }
    }
}
