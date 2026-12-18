package com.donglin.tabletennis.auth.vo;

import com.donglin.tabletennis.auth.entity.SysUser;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;

/**
 * 当前登录用户脱敏档案视图（严禁包含密码摘要字段）。
 */
public record UserProfileVO(
        Long id, String username, String phone, String nickname,
        Integer eloScore, Integer creditScore, BigDecimal balance, String status, String role) {

    public static UserProfileVO from(SysUser u) {
        String role = StringUtils.hasText(u.getRole()) ? u.getRole() : SysUser.ROLE_USER;
        return new UserProfileVO(
                u.getId(), u.getUsername(), u.getPhone(), u.getNickname(),
                u.getEloScore(), u.getCreditScore(), u.getBalance(), u.getStatus(), role);
    }
}
