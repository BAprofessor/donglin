package com.donglin.tabletennis.auth;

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
}
