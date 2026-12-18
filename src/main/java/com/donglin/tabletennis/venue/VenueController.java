package com.donglin.tabletennis.venue;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.cache.VenueCacheService;
import com.donglin.tabletennis.common.ApiResponse;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import com.donglin.tabletennis.venue.vo.VenueDetailVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 球馆信息查询接口。
 */
@Tag(name = "球馆与球台")
@Validated
@RestController
@RequestMapping("/api/venues")
@RequiredArgsConstructor
public class VenueController {

    private final VenueMapper venueMapper;
    private final VenueCacheService venueCacheService;

    @Operation(summary = "查询营业中的球馆列表")
    @GetMapping
    public ApiResponse<List<Venue>> listVenues() {
        return ApiResponse.ok(venueMapper.selectList(new LambdaQueryWrapper<Venue>()
                .eq(Venue::getStatus, Venue.STATUS_OPEN).orderByAsc(Venue::getId)));
    }

    @Operation(summary = "查询球馆及球台详情（走防穿透/防雪崩多级缓存）")
    @GetMapping("/{venueId}")
    public ApiResponse<VenueDetailVO> getVenueDetail(@PathVariable @Positive Long venueId) {
        return ApiResponse.ok(venueCacheService.getVenueDetail(venueId));
    }
}
