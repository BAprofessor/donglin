package com.donglin.tabletennis.venue.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 球台与共享发球机资源实体。
 *
 * @author donglin
 */
@Data
@TableName("pingpong_table")
public class PingpongTable {

    public static final String TYPE_VIP_RAINBOW = "VIP_RAINBOW";
    public static final String TYPE_NORMAL_TRAIN = "NORMAL_TRAIN";
    public static final String TYPE_ROBOT = "ROBOT";

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_MAINTENANCE = "MAINTENANCE";

    @TableId
    private Long id;
    private Long venueId;
    private String tableNo;
    private String tableName;
    private String tableType;
    private BigDecimal baseSlotPrice;
    private Integer totalStock;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
