package com.donglin.tabletennis.waitlist;

import java.time.Instant;

/**
 * 候补队列 ZSet Score 计算器：
 * score = 排队秒级时间戳 - (用户守约信用分 * 10)，实现同信用先到先得、高信用微幅优先。
 *
 * @author donglin
 */
public final class WaitlistScoreCalculator {

    private static final double CREDIT_WEIGHT_SECONDS = 10.0;

    private WaitlistScoreCalculator() {
    }

    public static double calculateScore(Instant joinTime, int creditScore) {
        return joinTime.getEpochSecond() - (creditScore * CREDIT_WEIGHT_SECONDS);
    }
}
