package com.donglin.tabletennis.venue;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.cache.VenueCacheService;
import com.donglin.tabletennis.venue.entity.Venue;
import com.donglin.tabletennis.venue.mapper.VenueMapper;
import com.donglin.tabletennis.venue.vo.VenueDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 球馆服务。
 *
 * @author donglin
 */
@Service
@RequiredArgsConstructor
public class VenueService {

    private final VenueMapper venueMapper;
    private final VenueCacheService venueCacheService;

    public List<Venue> listOpenVenues() {
        return venueMapper.selectList(
                new LambdaQueryWrapper<Venue>()
                        .eq(Venue::getStatus, Venue.STATUS_OPEN)
                        .orderByAsc(Venue::getId));
    }

    public VenueDetailVO getVenueDetail(Long venueId) {
        return venueCacheService.getVenueDetail(venueId);
    }
}
