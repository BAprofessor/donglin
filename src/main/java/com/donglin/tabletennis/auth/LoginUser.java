package com.donglin.tabletennis.auth;

import com.donglin.tabletennis.auth.entity.SysUser;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 线程上下文中的当前登录用户信息。
 *
 * @author donglin
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoginUser {

    private Long userId;
    private String username;
    private String nickname;
    private Integer eloScore;
    private Integer creditScore;
    private String role;

    @JsonIgnore
    public boolean isAdmin() {
        return SysUser.ROLE_ADMIN.equals(this.role);
    }
}
