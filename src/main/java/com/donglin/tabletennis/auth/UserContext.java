package com.donglin.tabletennis.auth;

import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;

/**
 * 基于 ThreadLocal 的请求级用户上下文。
 *
 * @author donglin
 */
public final class UserContext {

    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(LoginUser user) {
        HOLDER.set(user);
    }

    public static LoginUser get() {
        return HOLDER.get();
    }

    public static LoginUser requireUser() {
        LoginUser user = HOLDER.get();
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
