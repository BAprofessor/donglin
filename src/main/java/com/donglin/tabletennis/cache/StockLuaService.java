package com.donglin.tabletennis.cache;

import com.donglin.tabletennis.booking.BookingProgressConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 基于 Redis Lua 脚本的多时段原子预扣、幂等补偿回补与候补弹出服务。
 *
 * @author donglin
 */
@Service
@RequiredArgsConstructor
public class StockLuaService {

    private static final long REQUEST_PROGRESS_TTL_HOURS = 24L;

    private static final DefaultRedisScript<Long> PRE_DEDUCT_SCRIPT;
    private static final DefaultRedisScript<Long> COMPENSATE_SCRIPT;
    private static final DefaultRedisScript<String> WAITLIST_POP_SCRIPT;
    private static final DefaultRedisScript<Long> RESTORE_IF_PRESENT_SCRIPT;
    private static final DefaultRedisScript<Long> DECR_IF_PRESENT_SCRIPT;

    static {
        PRE_DEDUCT_SCRIPT = new DefaultRedisScript<>();
        PRE_DEDUCT_SCRIPT.setScriptSource(new ResourceScriptSource(new ClassPathResource("lua/slot_pre_deduct.lua")));
        PRE_DEDUCT_SCRIPT.setResultType(Long.class);

        COMPENSATE_SCRIPT = new DefaultRedisScript<>();
        COMPENSATE_SCRIPT.setScriptSource(new ResourceScriptSource(new ClassPathResource("lua/slot_compensate.lua")));
        COMPENSATE_SCRIPT.setResultType(Long.class);

        WAITLIST_POP_SCRIPT = new DefaultRedisScript<>();
        WAITLIST_POP_SCRIPT.setScriptSource(new ResourceScriptSource(new ClassPathResource("lua/waitlist_pop_one.lua")));
        WAITLIST_POP_SCRIPT.setResultType(String.class);

        RESTORE_IF_PRESENT_SCRIPT = new DefaultRedisScript<>();
        RESTORE_IF_PRESENT_SCRIPT.setScriptText("""
                if redis.call('EXISTS', KEYS[1]) == 1 then
                    return redis.call('INCR', KEYS[1])
                end
                return -1
                """);
        RESTORE_IF_PRESENT_SCRIPT.setResultType(Long.class);

        DECR_IF_PRESENT_SCRIPT = new DefaultRedisScript<>();
        DECR_IF_PRESENT_SCRIPT.setScriptText("""
                if redis.call('EXISTS', KEYS[1]) == 1 then
                    local cur = tonumber(redis.call('GET', KEYS[1]) or '0')
                    if cur > 0 then
                        return redis.call('DECR', KEYS[1])
                    end
                    return 0
                end
                return -1
                """);
        DECR_IF_PRESENT_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 原子预扣多时段库存并落盘预扣流水。
     *
     * @return 1=预扣成功, 0=重复请求, <0=第 -ret 个槽位库存不足
 *
 * @author donglin
     */
    public long preDeduct(long venueId, String requestId, List<Long> sortedSlotIds) {
        List<String> keys = buildKeys(venueId, requestId, sortedSlotIds);
        String slotIdsCsv = sortedSlotIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        Long res = stringRedisTemplate.execute(
                PRE_DEDUCT_SCRIPT,
                keys,
                requestId,
                String.valueOf(System.currentTimeMillis()),
                slotIdsCsv,
                String.valueOf(sortedSlotIds.size()));
        return res == null ? -1L : res;
    }

    /**
     * 幂等回补 Redis 库存（仅当预扣流水尚未被清除时执行 INCR）。
 *
 * @author donglin
     */
    public boolean compensate(long venueId, String requestId, List<Long> sortedSlotIds, String finalStatus) {
        List<String> keys = buildKeys(venueId, requestId, sortedSlotIds);
        Long removed = stringRedisTemplate.execute(
                COMPENSATE_SCRIPT,
                keys,
                requestId,
                finalStatus,
                String.valueOf(sortedSlotIds.size()));
        return removed != null && removed == 1L;
    }

    public void markRequestSuccess(long venueId, String requestId, long orderId) {
        String reqKey = RedisKeyConstants.bookingReqKey(venueId, requestId);
        stringRedisTemplate.opsForHash().put(
                reqKey, BookingProgressConstants.FIELD_STATUS, BookingProgressConstants.STATUS_SUCCESS);
        stringRedisTemplate.opsForHash().put(
                reqKey, BookingProgressConstants.FIELD_ORDER_ID, String.valueOf(orderId));
        stringRedisTemplate.expire(reqKey, Duration.ofHours(REQUEST_PROGRESS_TTL_HOURS));
        removePreDeductLog(venueId, requestId);
    }

    public void removePreDeductLog(long venueId, String requestId) {
        stringRedisTemplate.opsForHash().delete(RedisKeyConstants.preDeductLogKey(venueId), requestId);
    }

    public Map<Object, Object> getRequestProgress(long venueId, String requestId) {
        return stringRedisTemplate.opsForHash().entries(RedisKeyConstants.bookingReqKey(venueId, requestId));
    }

    public void restoreStockIfPresent(long venueId, long slotId) {
        stringRedisTemplate.execute(RESTORE_IF_PRESENT_SCRIPT, List.of(RedisKeyConstants.slotStockKey(venueId, slotId)));
    }

    public void syncSlotStock(long venueId, long slotId, int availableStock) {
        stringRedisTemplate.opsForValue().set(
                RedisKeyConstants.slotStockKey(venueId, slotId),
                String.valueOf(Math.max(0, availableStock)),
                Duration.ofDays(8));
    }

    public void decrStockIfPresent(long venueId, long slotId) {
        stringRedisTemplate.execute(DECR_IF_PRESENT_SCRIPT, List.of(RedisKeyConstants.slotStockKey(venueId, slotId)));
    }

    public void decrStocksIfPresent(long venueId, List<Long> slotIds) {
        if (slotIds == null || slotIds.isEmpty()) {
            return;
        }
        for (Long slotId : slotIds) {
            decrStockIfPresent(venueId, slotId);
        }
    }

    public Long popTopWaitlistId(long slotId) {
        String member = stringRedisTemplate.execute(
                WAITLIST_POP_SCRIPT,
                List.of(RedisKeyConstants.waitlistKey(slotId)));
        if (member == null || member.isBlank()) {
            return null;
        }
        return Long.parseLong(member);
    }

    private List<String> buildKeys(long venueId, String requestId, List<Long> sortedSlotIds) {
        List<String> keys = new ArrayList<>(2 + sortedSlotIds.size());
        keys.add(RedisKeyConstants.bookingReqKey(venueId, requestId));
        keys.add(RedisKeyConstants.preDeductLogKey(venueId));
        for (Long slotId : sortedSlotIds) {
            keys.add(RedisKeyConstants.slotStockKey(venueId, slotId));
        }
        return keys;
    }
}
