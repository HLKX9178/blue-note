package com.han.note.service.impl;

import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;

import static org.mockito.Mockito.*;

class InteractionOutboxTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final RocketMQTemplate mq = mock(RocketMQTemplate.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final InteractionOutbox box = new InteractionOutbox(db, null, mq, events);
    private final InteractionOutbox.Refresh key = new InteractionOutbox.Refresh(10L, 3L, true);
    private final InteractionOutbox.Row row = new InteractionOutbox.Row(5L, "evt", key, "topic", "body", 0);

    @Test
    void timeoutRetainsRowAndSchedulesRetry() {
        when(mq.syncSendOrderly(eq("topic"), any(Message.class), eq("10"), eq(3000L)))
                .thenThrow(new IllegalStateException("timeout"));
        box.deliver(row);
        verify(db).update(contains("UPDATE t_note_interaction_outbox"), eq(1), eq(2), eq(5L));
        verifyNoMoreInteractions(db);
    }

    @Test
    void onlyConfirmedMessageCanBeRemoved() {
        SendResult result = new SendResult();
        result.setSendStatus(SendStatus.SEND_OK);
        when(mq.syncSendOrderly(eq("topic"), any(Message.class), eq("10"), eq(3000L))).thenReturn(result);
        box.deliver(row);
        verify(events).publishEvent(key);
        verify(db).update(contains("DELETE FROM t_note_interaction_outbox"), eq(5L));
    }
}
