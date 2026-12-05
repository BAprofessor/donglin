package com.donglin.tabletennis.auth.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户与积分信用实体。
 *
 * @author donglin
 */
@Data
@TableName("sys_user")
public class SysUser {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ADMIN = "ADMIN";

    @TableId
    private Long id;
    private String username;
    private String phone;
    private String nickname;
    private String passwordHash;
    private Integer eloScore;
    private Integer creditScore;
    private BigDecimal balance;
    private String status;
    private String role;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
