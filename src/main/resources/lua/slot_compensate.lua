-- KEYS: [1] reqKey, [2] deductLogHashKey, [3..2+N] slotStockKeys
-- ARGV: [1] requestId, [2] finalStatus, [3] slotCount
local removed = redis.call('HDEL', KEYS[2], ARGV[1])
if removed == 1 then
    local slotCount = tonumber(ARGV[3])
    for i = 1, slotCount do
        if redis.call('EXISTS', KEYS[2 + i]) == 1 then
            redis.call('INCR', KEYS[2 + i])
        end
    end
end
redis.call('HSET', KEYS[1], 'status', ARGV[2])
redis.call('EXPIRE', KEYS[1], 86400)
return removed
