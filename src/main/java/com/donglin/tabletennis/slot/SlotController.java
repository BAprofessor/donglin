package com.donglin.tabletennis.slot;

import com.donglin.tabletennis.auth.AuthController;
import com.donglin.tabletennis.auth.AuthService;
import com.donglin.tabletennis.auth.LoginUser;
import com.donglin.tabletennis.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * 时间槽生成与 BitMap 极速空闲球台检索接口。
 *
 * @author donglin
 */
@Tag(name = "时间槽与BitMap检索")
@Validated
@RestController
@RequestMapping("/api/slots")
@RequiredArgsConstructor
public class SlotController {

    private final SlotService slotService;
    private final AuthService authService;

    @Operation(summary = "生成指定球馆某日全天28个半小时时间槽并初始化BitMap与热点库存")
    @PostMapping("/generate")
    public ApiResponse<SlotService.GenerateResult> generateDailySlots(
            @RequestParam @NotNull @Positive Long venueId,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "true") boolean markGoldenHoursHot) {
        return ApiResponse.ok(slotService.generateDailySlots(venueId, date, markGoldenHoursHot));
    }

    @Operation(summary = "BitMap按位与检索指定连续时间段内全部空闲的球台")
    @GetMapping("/available/exact")
    public ApiResponse<List<SlotService.ExactAvailableTableVO>> findExactAvailable(
            @RequestParam @NotNull @Positive Long venueId,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime startTime,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime endTime,
            @RequestParam(required = false) String tableType) {
        return ApiResponse.ok(slotService.findExactAvailableTables(venueId, date, startTime, endTime, tableType));
    }

    @Operation(summary = "BitMap滑动窗口检索指定时间窗内连续N个半小时空闲的球台与时段")
    @GetMapping("/available/window")
    public ApiResponse<List<SlotService.WindowAvailableTableVO>> findWindowAvailable(
            @RequestParam @NotNull @Positive Long venueId,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "18:00:00") @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime windowStart,
            @RequestParam(defaultValue = "22:00:00") @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime windowEnd,
            @RequestParam(defaultValue = "4") @Min(1) int durationSlots,
            @RequestParam(required = false) String tableType) {
        return ApiResponse.ok(slotService.findWindowAvailableTables(
                venueId, date, windowStart, windowEnd, durationSlots, tableType));
    }

    @Operation(summary = "查询全馆各球台28槽占用时间轴")
    @GetMapping("/timeline")
    public ApiResponse<List<SlotService.TableTimelineVO>> timeline(
            @RequestParam @NotNull @Positive Long venueId,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.ok(slotService.getVenueTimeline(venueId, date));
    }

    @Operation(summary = "查询全馆某日球台与发球机完整网格（含slotId、价格、模式、用户归属标记及28bit位图）")
    @GetMapping("/grid")
    public ApiResponse<SlotService.VenueSlotGridVO> grid(
            @RequestParam @NotNull @Positive Long venueId,
            @RequestParam @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            HttpServletRequest request) {
        Long currentUserId = null;
        String token = AuthController.extractBearerToken(request);
        if (StringUtils.hasText(token)) {
            LoginUser loginUser = authService.resolveToken(token);
            if (loginUser != null) {
                currentUserId = loginUser.getUserId();
            }
        }
        return ApiResponse.ok(slotService.getVenueSlotGrid(venueId, date, currentUserId));
    }
}
