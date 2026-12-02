package com.donglin.tabletennis.venue;

import com.donglin.tabletennis.common.ApiResponse;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.vo.VenueDetailVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 球馆信息查询接口。
 *
 * @author donglin
 */
@Tag(name = "球馆与球台")
@Validated
@RestController
@RequestMapping("/api/venues")
@RequiredArgsConstructor
public class VenueController {

    private final VenueService venueService;

    @Operation(summary = "查询营业中的球馆列表")
    @GetMapping
    public ApiResponse<List<Venue>> listVenues() {
        return ApiResponse.ok(venueService.listOpenVenues());
    }

    @Operation(summary = "查询球馆及球台详情（走防穿透/防雪崩多级缓存）")
    @GetMapping("/{venueId}")
    public ApiResponse<VenueDetailVO> getVenueDetail(@PathVariable @Positive Long venueId) {
        return ApiResponse.ok(venueService.getVenueDetail(venueId));
    }
}
