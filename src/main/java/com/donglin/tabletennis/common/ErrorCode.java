package com.donglin.tabletennis.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 平台统一业务错误码定义。
 *
 * @author donglin
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    SUCCESS(0, "ok"),
    PARAM_INVALID(40001, "请求参数不合法"),
    UNAUTHORIZED(40101, "未登录或登录令牌已失效"),
    FORBIDDEN(40301, "无权限执行该操作"),
    NOT_FOUND(40401, "目标资源不存在"),
    DUPLICATE_REQUEST(40901, "请勿重复提交请求"),
    SLOT_STOCK_INSUFFICIENT(40902, "所选球台或发球机时段库存不足"),
    CONCURRENT_CONFLICT(40903, "并发冲突，请重试"),
    ORDER_STATE_INVALID(40904, "当前订单状态不允许该操作"),
    ELO_SCORE_NOT_MATCH(40905, "当前业余积分不在约球局限定区间内"),
    WAITLIST_ALREADY_EXISTS(40906, "您已在该时段候补队列中"),
    BALANCE_INSUFFICIENT(40907, "账户余额不足"),
    ROBOT_LIMIT_EXCEEDED(40908, "同一时段共享发球机每人限租1台，请勿重复预订"),
    RATE_LIMITED(42901, "请求过于频繁，请稍后再试"),
    SYSTEM_ERROR(50000, "系统内部异常");

    private final int code;
    private final String defaultMessage;
}
