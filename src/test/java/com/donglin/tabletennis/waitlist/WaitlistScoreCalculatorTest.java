package com.donglin.tabletennis.waitlist;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertTrue;

class WaitlistScoreCalculatorTest {

    @Test
    void sameCreditScoreOrdersStrictlyByJoinTime() {
        Instant t1 = Instant.ofEpochSecond(1_765_000_000L);
        Instant t2 = Instant.ofEpochSecond(1_765_000_005L);

        double s1 = WaitlistScoreCalculator.calculateScore(t1, 100);
        double s2 = WaitlistScoreCalculator.calculateScore(t2, 100);

        assertTrue(s1 < s2, "同信用分先到者 score 必须更小以优先被 ZPOPMIN 弹出");
    }

    @Test
    void higherCreditGivesModestPriorityBonus() {
        Instant t1 = Instant.ofEpochSecond(1_765_000_000L);
        Instant t2 = Instant.ofEpochSecond(1_765_000_050L);

        double lowCreditEarlier = WaitlistScoreCalculator.calculateScore(t1, 100);
        double highCreditSlightlyLater = WaitlistScoreCalculator.calculateScore(t2, 120);

        // 120 vs 100 信用分带来 200 秒优势，抵消 50 秒晚到
        assertTrue(highCreditSlightlyLater < lowCreditEarlier);
    }
}
