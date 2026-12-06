-- KEYS: [1] reqKey, [2] deductLogHashKey, [3..2+N] slotStockKeys, [3+N..2+N+M] robotLimitKeys (均按venueId HashTag路由)
-- ARGV: [1] requestId, [2] timestampMs, [3] slotIdsCsv, [4] slotCount(N), [5] userId, [6] robotSlotIdsCsv, [7] robotSlotCount(M)
if redis.call('EXISTS', KEYS[1]) == 1 then
    return 0
end

local slotCount = tonumber(ARGV[4])
local robotSlotCount = tonumber(ARGV[7] or '0')
local userId = ARGV[5] or ''
local robotSlotIdsCsv = ARGV[6] or ''

for j = 1, robotSlotCount do
    if redis.call('HEXISTS', KEYS[2 + slotCount + j], userId) == 1 then
        return -(10000 + j)
    end
end

for i = 1, slotCount do
    local stock = tonumber(redis.call('GET', KEYS[2 + i]) or '-1')
    if stock < 1 then
        return -i
    end
end

for i = 1, slotCount do
    redis.call('DECR', KEYS[2 + i])
end

for j = 1, robotSlotCount do
    local limitKey = KEYS[2 + slotCount + j]
    redis.call('HSET', limitKey, userId, ARGV[1])
    redis.call('EXPIRE', limitKey, 691200)
end

redis.call('HSET', KEYS[1], 'status', 'PROCESSING', 'slots', ARGV[3], 'ts', ARGV[2])
redis.call('EXPIRE', KEYS[1], 86400)
redis.call('HSET', KEYS[2], ARGV[1], ARGV[3] .. '|' .. ARGV[2] .. '|' .. userId .. '|' .. robotSlotIdsCsv)
return 1
