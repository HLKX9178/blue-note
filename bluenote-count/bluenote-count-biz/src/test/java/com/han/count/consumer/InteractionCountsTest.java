package com.han.count.consumer;

import com.han.count.domain.mapper.NoteCountDOMapper;
import com.han.count.domain.mapper.UserCountDOMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InteractionCountsTest {
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final TransactionStatus status = mock(TransactionStatus.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final NoteCountDOMapper notes = mock(NoteCountDOMapper.class);
    private final UserCountDOMapper users = mock(UserCountDOMapper.class);
    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
    private final InteractionCounts counts = new InteractionCounts(
            new TransactionTemplate(manager), jdbc, notes, users, redis);

    @Test
    void duplicateDeliveryOnlyInvalidatesAgain() {
        when(manager.getTransaction(any())).thenReturn(status);
        when(jdbc.update(contains("ON CONFLICT"), eq("e1"))).thenReturn(1, 0);
        when(notes.insertOrUpdateLikeTotalByNoteId(1, 3L)).thenReturn(1);
        when(users.insertOrUpdateLikeTotalByUserId(1, 4L)).thenReturn(1);
        counts.apply("e1", 3L, 4L, 1, true);
        counts.apply("e1", 3L, 4L, 1, true);
        verify(notes).insertOrUpdateLikeTotalByNoteId(1, 3L);
        verify(users).insertOrUpdateLikeTotalByUserId(1, 4L);
        verify(redis, times(2)).delete(anyCollection());
    }

    @Test
    void failedSecondCountRollsBackAndIsNotAcknowledged() {
        when(manager.getTransaction(any())).thenReturn(status);
        when(jdbc.update(contains("ON CONFLICT"), eq("e2"))).thenReturn(1);
        when(notes.insertOrUpdateCollectTotalByNoteId(-1, 3L)).thenReturn(1);
        when(users.insertOrUpdateCollectTotalByUserId(-1, 4L)).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> counts.apply("e2", 3L, 4L, 0, false));
        verify(manager).rollback(status);
        verifyNoInteractions(redis);
    }

    @Test
    void newMessagesDoNotEnterLegacyBatch() {
        InteractionCounts target = mock(InteractionCounts.class);
        var consumer = new CountNoteCollectConsumer(target, null, null);
        consumer.onMessage("{\"eventId\":\"abc\",\"noteId\":3,\"noteCreatorId\":4,\"type\":0}");
        verify(target).apply("abc", 3L, 4L, 0, false);
    }
}
