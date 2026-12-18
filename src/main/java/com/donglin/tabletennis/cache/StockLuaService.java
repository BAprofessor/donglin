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
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 基于 Redis Lua 脚本的多时段原子预扣、幂等补偿回补与候补窥视/移除服务。
 */
@Service
@RequiredArgsConstructor
public class StockLuaService {

    public static final long ROBOT_LIMIT_ERROR_BASE = -10000L;
    private static final long REQUEST_PROGRESS_TTL_HOURS = 24L;
    private static final long ROBOT_LIMIT_TTL_DAYS = 8L;

    private static final DefaultRedisScript<Long> PRE_DEDUCT_SCRIPT = resourceScript("lua/slot_pre_deduct.lua");
    private static final DefaultRedisScript<Long> COMPENSATE_SCRIPT = resourceScript("lua/slot_compensate.lua");
    private static final DefaultRedisScript<Long> RESTORE_IF_PRESENT_SCRIPT = inlineScript("""
            if redis.call('EXISTS', KEYS[1]) == 1 then
                return redis.call('INCR', KEYS[1])
            end
            return -1
            """);
    private static final DefaultRedisScript<Long> DECR_IF_PRESENT_SCRIPT = inlineScript("""
            if redis.call('EXISTS', KEYS[1]) == 1 then
                local cur = tonumber(redis.call('GET', KEYS[1]) or '0')
                if cur > 0 then
                    return redis.call('DECR', KEYS[1])
                end
                return 0
            end
            return -1
            """);
    private static final DefaultRedisScript<Long> MARK_ROBOT_LIMIT_SCRIPT = inlineScript("""
            local ttl = tonumber(ARGV[3])
            for i = 1, #KEYS do
                redis.call('HSET', KEYS[i], ARGV[1], ARGV[2])
                redis.call('EXPIRE', KEYS[i], ttl)
            end
            return #KEYS
            """);
    private static final DefaultRedisScript<Long> RELEASE_ROBOT_LIMIT_IF_OWNED_SCRIPT = inlineScript("""
            local released = 0
            for i = 1, #KEYS do
                if redis.call('HGET', KEYS[i], ARGV[1]) == ARGV[2] then
                    released = released + redis.call('HDEL', KEYS[i], ARGV[1])
                end
            end
            return released
            """);

    private final StringRedisTemplate stringRedisTemplate;

    private static DefaultRedisScript<Long> resourceScript(String path) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource(path)));
        script.setResultType(Long.class);
        return script;
    }

    private static DefaultRedisScript<Long> inlineScript(String text) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>(text, Long.class);
        return script;
    }

    public long preDeduct(
            long venueId, long userId, String requestId, List<Long> sortedSlotIds, List<Long> sortedRobotSlotIds) {
        List<Long> robotIds = sortedRobotSlotIds == null ? List.of() : sortedRobotSlotIds;
        Long res = stringRedisTemplate.execute(
                PRE_DEDUCT_SCRIPT,
                buildKeys(venueId, requestId, sortedSlotIds, robotIds),
                requestId,
                String.valueOf(System.currentTimeMillis()),
                joinIds(sortedSlotIds),
                String.valueOf(sortedSlotIds.size()),
                String.valueOf(userId),
                joinIds(robotIds),
                String.valueOf(robotIds.size()));
        return res == null ? -1L : res;
    }

    public long preDeduct(long venueId, String requestId, List<Long> sortedSlotIds) {
        return preDeduct(venueId, 0L, requestId, sortedSlotIds, List.of());
    }

    public boolean compensate(
            long venueId, Long userId, String requestId, List<Long> sortedSlotIds,
            List<Long> sortedRobotSlotIds, String finalStatus, String reason) {
        List<Long> robotIds = (userId == null || sortedRobotSlotIds == null) ? List.of() : sortedRobotSlotIds;
        Long removed = stringRedisTemplate.execute(
                COMPENSATE_SCRIPT,
                buildKeys(venueId, requestId, sortedSlotIds, robotIds),
                requestId,
                finalStatus,
                String.valueOf(sortedSlotIds.size()),
                userId == null ? "" : String.valueOf(userId),
                String.valueOf(robotIds.size()),
                reason == null ? "" : reason);
        return removed != null && removed == 1L;
    }

    public void markRobotLimitOwned(long venueId, long userId, String requestId, List<Long> robotSlotIds) {
        if (robotSlotIds == null || robotSlotIds.isEmpty()) {
            return;
        }
        stringRedisTemplate.execute(
                MARK_ROBOT_LIMIT_SCRIPT,
                robotLimitKeys(venueId, robotSlotIds),
                String.valueOf(userId),
                requestId,
                String.valueOf(Duration.ofDays(ROBOT_LIMIT_TTL_DAYS).getSeconds()));
    }

    public void releaseRobotLimitIfOwned(long venueId, long userId, String requestId, List<Long> robotSlotIds) {
        if (robotSlotIds == null || robotSlotIds.isEmpty() || requestId == null || requestId.isBlank()) {
            return;
        }
        stringRedisTemplate.execute(
                RELEASE_ROBOT_LIMIT_IF_OWNED_SCRIPT,
                robotLimitKeys(venueId, robotSlotIds),
                String.valueOf(userId),
                requestId);
    }

    public void markRequestSuccess(long venueId, String requestId, long orderId) {
        String reqKey = RedisKeyConstants.bookingReqKey(venueId, requestId);
        stringRedisTemplate.opsForHash().put(reqKey, BookingProgressConstants.FIELD_STATUS, BookingProgressConstants.STATUS_SUCCESS);
        stringRedisTemplate.opsForHash().put(reqKey, BookingProgressConstants.FIELD_ORDER_ID, String.valueOf(orderId));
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
                Duration.ofDays(ROBOT_LIMIT_TTL_DAYS));
    }

    public void decrStocksIfPresent(long venueId, List<Long> slotIds) {
        if (slotIds == null || slotIds.isEmpty()) {
            return;
        }
        for (Long slotId : slotIds) {
            stringRedisTemplate.execute(DECR_IF_PRESENT_SCRIPT, List.of(RedisKeyConstants.slotStockKey(venueId, slotId)));
        }
    }

    public Long peekTopWaitlistId(long slotId) {
        Set<String> members = stringRedisTemplate.opsForZSet().range(RedisKeyConstants.waitlistKey(slotId), 0, 0);
        if (members == null || members.isEmpty()) {
            return null;
        }
        String first = members.iterator().next();
        return (first == null || first.isBlank()) ? null : Long.parseLong(first);
    }

    public void removeWaitlistId(long slotId, long waitlistId) {
        stringRedisTemplate.opsForZSet().remove(RedisKeyConstants.waitlistKey(slotId), String.valueOf(waitlistId));
    }

    private static String joinIds(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private static List<String> robotLimitKeys(long venueId, List<Long> robotSlotIds) {
        return robotSlotIds.stream().map(id -> RedisKeyConstants.robotUserLimitKey(venueId, id)).toList();
    }

    private static List<String> buildKeys(
            long venueId, String requestId, List<Long> sortedSlotIds, List<Long> sortedRobotSlotIds) {
        List<String> keys = new ArrayList<>(2 + sortedSlotIds.size() + sortedRobotSlotIds.size());
        keys.add(RedisKeyConstants.bookingReqKey(venueId, requestId));
        keys.add(RedisKeyConstants.preDeductLogKey(venueId));
        sortedSlotIds.forEach(id -> keys.add(RedisKeyConstants.slotStockKey(venueId, id)));
        sortedRobotSlotIds.forEach(id -> keys.add(RedisKeyConstants.robotUserLimitKey(venueId, id)));
        return keys;
    }
}
