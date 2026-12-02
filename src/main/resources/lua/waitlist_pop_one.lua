-- KEYS: [1] waitlistZSetKey
local res = redis.call('ZPOPMIN', KEYS[1], 1)
if #res == 0 then
    return nil
end
return res[1]
