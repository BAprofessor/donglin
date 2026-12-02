package com.donglin.tabletennis.venue.vo;

import com.donglin.tabletennis.venue.entity.PingpongTable;
import com.donglin.tabletennis.venue.entity.Venue;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 球馆及旗下球台配置详情视图。
 *
 * @author donglin
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VenueDetailVO {

    private Venue venue;
    private List<PingpongTable> tables;
}
