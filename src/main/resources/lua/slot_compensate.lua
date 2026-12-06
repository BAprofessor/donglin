-- KEYS: [1] reqKey, [2] deductLogHashKey, [3..2+N] slotStockKeys, [3+N..2+N+M] robotLimitKeys
-- ARGV: [1] requestId, [2] finalStatus, [3] slotCount(N), [4] userId, [5] robotSlotCount(M), [6] reason
local removed = redis.call('HDEL', KEYS[2], ARGV[1])
if removed == 1 then
    local slotCount = tonumber(ARGV[3])
    for i = 1, slotCount do
        if redis.call('EXISTS', KEYS[2 + i]) == 1 then
            redis.call('INCR', KEYS[2 + i])
        end
    end
    local robotSlotCount = tonumber(ARGV[5] or '0')
    local userId = ARGV[4] or ''
    if robotSlotCount > 0 and userId ~= '' then
        for j = 1, robotSlotCount do
            local limitKey = KEYS[2 + slotCount + j]
            if redis.call('HGET', limitKey, userId) == ARGV[1] then
                redis.call('HDEL', limitKey, userId)
            end
        end
    end
end
redis.call('HSET', KEYS[1], 'status', ARGV[2])
if ARGV[6] ~= nil and ARGV[6] ~= '' then
    redis.call('HSET', KEYS[1], 'reason', ARGV[6])
end
redis.call('EXPIRE', KEYS[1], 86400)
return removed
