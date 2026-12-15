package com.han.count.consumer;

import com.han.count.constant.RedisKeyConstants;
import com.han.count.domain.mapper.NoteCountDOMapper;
import com.han.count.domain.mapper.UserCountDOMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/** 同一事务写消费记录、笔记计数和作者计数。只有提交后才清除缓存。 */
@Service
@RequiredArgsConstructor
public class InteractionCounts {
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;
    private final NoteCountDOMapper notes;
    private final UserCountDOMapper users;
    private final RedisTemplate<String, Object> redis;

    public void apply(String id, Long noteId, Long creatorId, Integer type, boolean like) {
        if (id == null || id.isBlank() || noteId == null || creatorId == null
                || type == null || (type != 0 && type != 1)) {
            throw new IllegalArgumentException("Invalid interaction fields");
        }
        int delta = type == 1 ? 1 : -1;
        transactions.executeWithoutResult(tx -> {
            if (jdbc.update("INSERT INTO t_note_interaction_inbox(event_id) VALUES (?) ON CONFLICT DO NOTHING", id) == 0) {
                return;
            }
            int noteRows = like ? notes.insertOrUpdateLikeTotalByNoteId(delta, noteId)
                    : notes.insertOrUpdateCollectTotalByNoteId(delta, noteId);
            int userRows = like ? users.insertOrUpdateLikeTotalByUserId(delta, creatorId)
                    : users.insertOrUpdateCollectTotalByUserId(delta, creatorId);
            if (noteRows != 1 || userRows != 1) throw new IllegalStateException("Missing count update");
        });
        // 清缓存失败也抛出，重投时可以再次清理，但不重复修改计数。
        redis.delete(List.of(RedisKeyConstants.buildCountNoteKey(noteId),
                RedisKeyConstants.buildCountUserKey(creatorId)));
    }
}
