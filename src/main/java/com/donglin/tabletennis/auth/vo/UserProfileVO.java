package com.donglin.tabletennis.auth.vo;

import java.math.BigDecimal;

/**
 * 当前登录用户脱敏档案视图（严禁包含密码摘要字段）。
 *
 * @author donglin
 */
public record UserProfileVO(
        Long id,
        String username,
        String phone,
        String nickname,
        Integer eloScore,
        Integer creditScore,
        BigDecimal balance,
        String status,
        String role
) {
}
