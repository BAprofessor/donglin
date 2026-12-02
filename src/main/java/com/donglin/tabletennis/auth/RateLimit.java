package com.donglin.tabletennis.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 基于 Redis Lua 计数器的接口防刷限流注解。
 *
 * @author donglin
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {

    String scope() default "api";

    int windowSeconds() default 10;

    int maxRequests() default 20;

    LimitDimension dimension() default LimitDimension.USER;

    enum LimitDimension {
        USER,
        IP
    }
}
