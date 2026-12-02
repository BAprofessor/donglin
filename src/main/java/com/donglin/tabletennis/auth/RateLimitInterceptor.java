package com.donglin.tabletennis.auth;

import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;

/**
 * 基于 Redis Lua 原子计数器的限流拦截器。
 *
 * @author donglin
 */
@Component
@RequiredArgsConstructor
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT;

    static {
        RATE_LIMIT_SCRIPT = new DefaultRedisScript<>();
        RATE_LIMIT_SCRIPT.setResultType(Long.class);
        RATE_LIMIT_SCRIPT.setScriptText("""
                local current = redis.call('INCR', KEYS[1])
                if current == 1 then
                    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
                end
                return current
                """);
    }

    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        RateLimit rateLimit = method.getMethodAnnotation(RateLimit.class);
        if (rateLimit == null) {
            return true;
        }
        String identity = resolveIdentity(request, rateLimit.dimension());
        String key = RedisKeyConstants.rateLimitKey(rateLimit.scope(), identity);
        Long count = stringRedisTemplate.execute(
                RATE_LIMIT_SCRIPT,
                List.of(key),
                String.valueOf(rateLimit.windowSeconds()));
        if (count != null && count > rateLimit.maxRequests()) {
            throw new BusinessException(ErrorCode.RATE_LIMITED);
        }
        return true;
    }

    private String resolveIdentity(HttpServletRequest request, RateLimit.LimitDimension dimension) {
        if (dimension == RateLimit.LimitDimension.USER) {
            LoginUser user = UserContext.get();
            if (user != null) {
                return "u:" + user.getUserId();
            }
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return "ip:" + forwarded.split(",")[0].trim();
        }
        return "ip:" + request.getRemoteAddr();
    }
}
