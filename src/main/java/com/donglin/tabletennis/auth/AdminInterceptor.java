package com.donglin.tabletennis.auth;

import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 管理员角色权限拦截器（需在 AuthInterceptor 之后执行）。
 *
 * @author donglin
 */
@Component
public class AdminInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        LoginUser current = UserContext.requireUser();
        if (!current.isAdmin()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅管理员可访问该操作");
        }
        return true;
    }
}
