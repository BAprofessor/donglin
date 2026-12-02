package com.donglin.tabletennis.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.waitlist.entity.WaitlistOrder;
import com.donglin.tabletennis.waitlist.mapper.WaitlistOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 过期候补单扫描退款任务（每 60 秒执行）：
 * 防止开赛前 1 小时未收到退订释放事件时，用户冻结金额永久滞留。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WaitlistExpireTask {

    private static final long FIXED_DELAY_MS = 60_000L;
    private static final long INITIAL_DELAY_MS = 35_000L;
    private static final int BATCH_LIMIT = 200;

    private final WaitlistOrderMapper waitlistOrderMapper;
    private final SysUserMapper sysUserMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final TransactionTemplate transactionTemplate;

    @Scheduled(fixedDelay = FIXED_DELAY_MS, initialDelay = INITIAL_DELAY_MS)
    public void refundExpiredWaitlists() {
        List<WaitlistOrder> expiredList = waitlistOrderMapper.selectList(
                new LambdaQueryWrapper<WaitlistOrder>()
                        .eq(WaitlistOrder::getStatus, WaitlistOrder.STATUS_WAITING)
                        .le(WaitlistOrder::getExpireTime, LocalDateTime.now())
                        .orderByAsc(WaitlistOrder::getExpireTime)
                        .last("LIMIT " + BATCH_LIMIT));
        if (expiredList.isEmpty()) {
            return;
        }

        int refundedCount = 0;
        for (WaitlistOrder wl : expiredList) {
            try {
                Boolean refunded = transactionTemplate.execute(status -> {
                    int rows = waitlistOrderMapper.markExpiredIfPast(wl.getId());
                    if (rows > 0) {
                        sysUserMapper.refundBalance(wl.getUserId(), wl.getFrozenAmount());
                        return Boolean.TRUE;
                    }
                    return Boolean.FALSE;
                });
                if (Boolean.TRUE.equals(refunded)) {
                    stringRedisTemplate.opsForZSet().remove(
                            RedisKeyConstants.waitlistKey(wl.getSlotId()),
                            String.valueOf(wl.getId()));
                    refundedCount++;
                }
            } catch (Exception ex) {
                log.error("Failed to refund expired waitlist: waitlistId={}", wl.getId(), ex);
            }
        }
        if (refundedCount > 0) {
            log.info("Refunded expired waitlist orders: count={}", refundedCount);
        }
    }
}
