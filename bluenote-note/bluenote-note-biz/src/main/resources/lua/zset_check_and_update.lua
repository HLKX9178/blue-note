-- ZSET 列表：校验并更新（点赞 / 收藏共用，上限作运行时参数）
-- KEYS[1] ZSET Key
-- ARGV[1] 笔记 ID（member）
-- ARGV[2] 时间戳（score）
-- ARGV[3] ZSET 上限（点赞 100 / 收藏 300）
-- 返回：-1 ZSET 不存在（需回源初始化） / 0 更新成功
local key = KEYS[1]
local noteId = ARGV[1]
local timestamp = ARGV[2]
local maxSize = tonumber(ARGV[3])

if redis.call('EXISTS', key) == 0 then
    return -1
end

-- 先更新再裁剪，重复刷新同一条记录不会逐次移除其他成员。
redis.call('ZADD', key, timestamp, noteId)
local overflow = redis.call('ZCARD', key) - maxSize
if overflow > 0 then
    redis.call('ZREMRANGEBYRANK', key, 0, overflow - 1)
end
return 0
