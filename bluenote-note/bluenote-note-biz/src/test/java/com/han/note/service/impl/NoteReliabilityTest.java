package com.han.note.service.impl;

import com.han.framework.biz.context.holder.LoginUserContextHolder;
import com.han.framework.common.exception.BizException;
import com.han.note.domain.dataobject.NoteDO;
import com.han.note.domain.dataobject.NoteLikeDO;
import com.han.note.domain.mapper.NoteDOMapper;
import com.han.note.domain.mapper.NoteLikeDOMapper;
import com.han.note.model.vo.FindNoteDetailReqVO;
import com.han.note.model.vo.FindPublishedNoteListReqVO;
import com.han.note.model.vo.LikeNoteReqVO;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NoteReliabilityTest {
    private final NoteDOMapper notes = mock(NoteDOMapper.class);
    private final NoteLikeDOMapper likes = mock(NoteLikeDOMapper.class);
    private final InteractionOutbox outbox = mock(InteractionOutbox.class);
    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
    private final NoteServiceImpl service = new NoteServiceImpl(outbox, notes, likes, null, null,
            null, null, null, null, redis, null, null, null);

    @AfterEach
    void cleanup() {
        LoginUserContextHolder.remove();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void onlyConfirmedCommitReportsPublished() {
        TransactionSendResult r = new TransactionSendResult();
        r.setSendStatus(SendStatus.SEND_OK);
        r.setLocalTransactionState(LocalTransactionState.ROLLBACK_MESSAGE);
        assertEquals("NOTE-20001", NoteServiceImpl.publishResult(3L, r).getErrorCode());
        r.setLocalTransactionState(LocalTransactionState.UNKNOW);
        assertEquals("NOTE-20012", NoteServiceImpl.publishResult(3L, r).getErrorCode());
        assertEquals(3L, NoteServiceImpl.publishResult(3L, null).getData());
        r.setLocalTransactionState(LocalTransactionState.COMMIT_MESSAGE);
        assertTrue(NoteServiceImpl.publishResult(3L, r).isSuccess());
        r.setSendStatus(SendStatus.FLUSH_DISK_TIMEOUT);
        assertEquals("NOTE-20012", NoteServiceImpl.publishResult(3L, r).getErrorCode());
    }

    @Test
    void ignoresPlaceholderAndStaleVisibilityInCache() {
        String json = "{\"id\":3,\"creatorId\":4,\"visible\":0}";
        var access = NoteDO.builder().id(3L).creatorId(4L).visible(0).contentEmpty(false).build();
        assertNull(NoteServiceImpl.usableDetail(json, access));
        assertNull(NoteServiceImpl.usableDetail("null", access));
        access.setContentEmpty(true);
        assertNotNull(NoteServiceImpl.usableDetail(json, access));
        access.setVisible(1);
        assertNull(NoteServiceImpl.usableDetail(json, access));
    }

    @Test
    void currentPrivacyCheckedBeforeReadingCache() {
        when(notes.selectAccess(3L)).thenReturn(NoteDO.builder().creatorId(4L).visible(1).build());
        LoginUserContextHolder.setUserId(10L);
        var request = new FindNoteDetailReqVO(3L);
        assertEquals("NOTE-20003", assertThrows(BizException.class,
                () -> service.findNoteDetail(request)).getErrorCode());
        when(notes.selectAccess(3L)).thenReturn(null);
        assertEquals("NOTE-20002", assertThrows(BizException.class,
                () -> service.findNoteDetail(request)).getErrorCode());
        verifyNoInteractions(redis);
    }

    @Test
    @SuppressWarnings("unchecked")
    void authorPageWithPrivateEntryIsRequeried() {
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn("[{\"noteId\":3,\"title\":\"old\"}]");
        when(notes.selectPublicIds(List.of(3L), 4L)).thenReturn(List.of());
        when(notes.selectPublishedNoteListByUserIdAndCursor(4L, null)).thenReturn(List.of());
        var result = service.findPublishedNoteList(new FindPublishedNoteListReqVO(4L, null));
        assertNull(result.getData());
        verify(notes).selectPublicIds(List.of(3L), 4L);
        verify(notes).selectPublishedNoteListByUserIdAndCursor(4L, null);
    }

    @Test
    void duplicateLikeDoesNotEnqueueAnotherCount() {
        LoginUserContextHolder.setUserId(10L);
        when(notes.selectAccess(3L)).thenReturn(NoteDO.builder().creatorId(4L).visible(0).build());
        when(likes.insertOrUpdateLike(any(NoteLikeDO.class))).thenReturn(1, 0);
        TransactionSynchronizationManager.initSynchronization();
        assertTrue(service.likeNote(new LikeNoteReqVO(3L)).isSuccess());
        assertEquals("NOTE-20008", assertThrows(BizException.class,
                () -> service.likeNote(new LikeNoteReqVO(3L))).getErrorCode());
        verify(outbox).append(anyString(), eq(new InteractionOutbox.Refresh(10L, 3L, true)),
                anyString(), contains("eventId"));
        verifyNoInteractions(redis);
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
    }
}
