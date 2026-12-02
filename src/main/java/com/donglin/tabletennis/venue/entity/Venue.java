package com.donglin.tabletennis.venue.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 乒乓球馆实体。
 *
 * @author donglin
 */
@Data
@TableName("venue")
public class Venue {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_CLOSED = "CLOSED";

    @TableId
    private Long id;
    private String name;
    private String city;
    private String address;
    private LocalTime openTime;
    private LocalTime closeTime;
    private Integer robotCount;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
