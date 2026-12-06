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
 * 基于 Redis Lua 脚本的多时段原子预扣、幂等补偿回补与候补弹出服务。
 *
 * @author donglin
 */
@Service
@RequiredArgsConstructor
public class StockLuaService {

    public static final long ROBOT_LIMIT_ERROR_BASE = -10000L;
    private static final long REQUEST_PROGRESS_TTL_HOURS = 24L;
    private static final long ROBOT_LIMIT_TTL_DAYS = 8L;

    private static final DefaultRedisScript<Long> PRE_DEDUCT_SCRIPT;
    private static final DefaultRedisScript<Long> COMPENSATE_SCRIPT;
    private static final DefaultRedisScript<String> WAITLIST_POP_SCRIPT;
    private static final DefaultRedisScript<Long> RESTORE_IF_PRESENT_SCRIPT;
    private static final DefaultRedisScript<Long> DECR_IF_PRESENT_SCRIPT;
    private static final DefaultRedisScript<Long> MARK_ROBOT_LIMIT_SCRIPT;
    private static final DefaultRedisScript<Long> RELEASE_ROBOT_LIMIT_IF_OWNED_SCRIPT;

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

        MARK_ROBOT_LIMIT_SCRIPT = new DefaultRedisScript<>();
        MARK_ROBOT_LIMIT_SCRIPT.setScriptText("""
                local ttl = tonumber(ARGV[3])
                for i = 1, #KEYS do
                    redis.call('HSET', KEYS[i], ARGV[1], ARGV[2])
                    redis.call('EXPIRE', KEYS[i], ttl)
                end
                return #KEYS
                """);
        MARK_ROBOT_LIMIT_SCRIPT.setResultType(Long.class);

        RELEASE_ROBOT_LIMIT_IF_OWNED_SCRIPT = new DefaultRedisScript<>();
        RELEASE_ROBOT_LIMIT_IF_OWNED_SCRIPT.setScriptText("""
                local released = 0
                for i = 1, #KEYS do
                    if redis.call('HGET', KEYS[i], ARGV[1]) == ARGV[2] then
                        released = released + redis.call('HDEL', KEYS[i], ARGV[1])
                    end
                end
                return released
                """);
        RELEASE_ROBOT_LIMIT_IF_OWNED_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 原子预扣多时段库存、校验共享发球机一人一单并落盘预扣流水。
     *
     * @return 1=预扣成功, 0=重复请求, &lt; -10000=发球机一人一单拦截, 其余 &lt; 0=第 -ret 个槽位库存不足
     */
    public long preDeduct(
            long venueId, long userId, String requestId, List<Long> sortedSlotIds, List<Long> sortedRobotSlotIds) {
        List<Long> robotIds = sortedRobotSlotIds == null ? List.of() : sortedRobotSlotIds;
        List<String> keys = buildKeys(venueId, requestId, sortedSlotIds, robotIds);
        String slotIdsCsv = sortedSlotIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        String robotSlotIdsCsv = robotIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        Long res = stringRedisTemplate.execute(
                PRE_DEDUCT_SCRIPT,
                keys,
                requestId,
                String.valueOf(System.currentTimeMillis()),
                slotIdsCsv,
                String.valueOf(sortedSlotIds.size()),
                String.valueOf(userId),
                robotSlotIdsCsv,
                String.valueOf(robotIds.size()));
        return res == null ? -1L : res;
    }

    /**
     * 兼容重载：无发球机限购槽位时直接预扣。
     */
    public long preDeduct(long venueId, String requestId, List<Long> sortedSlotIds) {
        return preDeduct(venueId, 0L, requestId, sortedSlotIds, List.of());
    }

    /**
     * 幂等回补 Redis 库存与发球机限购占位（仅当预扣流水尚未被清除且占位归属本 requestId 时执行）。
     */
    public boolean compensate(
            long venueId, Long userId, String requestId, List<Long> sortedSlotIds,
            List<Long> sortedRobotSlotIds, String finalStatus, String reason) {
        List<Long> robotIds = (userId == null || sortedRobotSlotIds == null) ? List.of() : sortedRobotSlotIds;
        List<String> keys = buildKeys(venueId, requestId, sortedSlotIds, robotIds);
        Long removed = stringRedisTemplate.execute(
                COMPENSATE_SCRIPT,
                keys,
                requestId,
                finalStatus,
                String.valueOf(sortedSlotIds.size()),
                userId == null ? "" : String.valueOf(userId),
                String.valueOf(robotIds.size()),
                reason == null ? "" : reason);
        return removed != null && removed == 1L;
    }

    /**
     * 兼容重载：无发球机限购槽位或无失败原因时的补偿回补。
     */
    public boolean compensate(long venueId, String requestId, List<Long> sortedSlotIds, String finalStatus) {
        return compensate(venueId, null, requestId, sortedSlotIds, List.of(), finalStatus, "");
    }

    /**
     * 同步落单成功后写入共享发球机一人一单 Redis 占位（保证后续同槽热门异步请求在入口即被拦截）。
     */
    public void markRobotLimitOwned(long venueId, long userId, String requestId, List<Long> robotSlotIds) {
        if (robotSlotIds == null || robotSlotIds.isEmpty()) {
            return;
        }
        List<String> keys = robotSlotIds.stream()
                .map(slotId -> RedisKeyConstants.robotUserLimitKey(venueId, slotId))
                .toList();
        stringRedisTemplate.execute(
                MARK_ROBOT_LIMIT_SCRIPT,
                keys,
                String.valueOf(userId),
                requestId,
                String.valueOf(Duration.ofDays(ROBOT_LIMIT_TTL_DAYS).getSeconds()));
    }

    /**
     * 取消或超时释放订单后，按 requestId 归属校验释放共享发球机 Redis 占位，防止误删新订单占位。
     */
    public void releaseRobotLimitIfOwned(long venueId, long userId, String requestId, List<Long> robotSlotIds) {
        if (robotSlotIds == null || robotSlotIds.isEmpty() || requestId == null || requestId.isBlank()) {
            return;
        }
        List<String> keys = robotSlotIds.stream()
                .map(slotId -> RedisKeyConstants.robotUserLimitKey(venueId, slotId))
                .toList();
        stringRedisTemplate.execute(
                RELEASE_ROBOT_LIMIT_IF_OWNED_SCRIPT,
                keys,
                String.valueOf(userId),
                requestId);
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

    /**
     * 只读窥视候补 ZSet 队头（最小 score），不弹出元素。
     * 配合 RocketMQ ORDERLY 单线程顺序消费与 DB 事务提交后 ZREM，防止事务异常回滚导致候补丢队。
     */
    public Long peekTopWaitlistId(long slotId) {
        Set<String> members = stringRedisTemplate.opsForZSet().range(RedisKeyConstants.waitlistKey(slotId), 0, 0);
        if (members == null || members.isEmpty()) {
            return null;
        }
        String first = members.iterator().next();
        if (first == null || first.isBlank()) {
            return null;
        }
        return Long.parseLong(first);
    }

    /**
     * 在 DB 事务提交或确认候补失效后，显式从 ZSet 中移除指定候补单。
     */
    public void removeWaitlistId(long slotId, long waitlistId) {
        stringRedisTemplate.opsForZSet().remove(
                RedisKeyConstants.waitlistKey(slotId), String.valueOf(waitlistId));
    }

    /**
     * @deprecated 已由 {@link #peekTopWaitlistId(long)} + 事务提交后 {@link #removeWaitlistId(long, long)} 替代，
     * 避免先弹队列后 DB 事务异常回滚导致候补丢队。
     */
    @Deprecated
    public Long popTopWaitlistId(long slotId) {
        String member = stringRedisTemplate.execute(
                WAITLIST_POP_SCRIPT,
                List.of(RedisKeyConstants.waitlistKey(slotId)));
        if (member == null || member.isBlank()) {
            return null;
        }
        return Long.parseLong(member);
    }

    private List<String> buildKeys(
            long venueId, String requestId, List<Long> sortedSlotIds, List<Long> sortedRobotSlotIds) {
        List<String> keys = new ArrayList<>(2 + sortedSlotIds.size() + sortedRobotSlotIds.size());
        keys.add(RedisKeyConstants.bookingReqKey(venueId, requestId));
        keys.add(RedisKeyConstants.preDeductLogKey(venueId));
        for (Long slotId : sortedSlotIds) {
            keys.add(RedisKeyConstants.slotStockKey(venueId, slotId));
        }
        for (Long robotSlotId : sortedRobotSlotIds) {
            keys.add(RedisKeyConstants.robotUserLimitKey(venueId, robotSlotId));
        }
        return keys;
    }
}
