-- KEYS: [1] reqKey, [2] deductLogHashKey, [3..2+N] slotStockKeys (按venueId HashTag路由且slotId升序)
-- ARGV: [1] requestId, [2] timestampMs, [3] slotIdsCsv, [4] slotCount
if redis.call('EXISTS', KEYS[1]) == 1 then
    return 0
end

local slotCount = tonumber(ARGV[4])
for i = 1, slotCount do
    local stock = tonumber(redis.call('GET', KEYS[2 + i]) or '-1')
    if stock < 1 then
        return -i
    end
end

for i = 1, slotCount do
    redis.call('DECR', KEYS[2 + i])
end

redis.call('HSET', KEYS[1], 'status', 'PROCESSING', 'slots', ARGV[3], 'ts', ARGV[2])
redis.call('EXPIRE', KEYS[1], 86400)
redis.call('HSET', KEYS[2], ARGV[1], ARGV[3] .. '|' .. ARGV[2])
return 1
