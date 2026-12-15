package com.han.note.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/** 每次只锁一条待发记录。发送成功后若进程退出，重发沿用同一个 eventId。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InteractionOutbox {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final RocketMQTemplate mq;
    private final ApplicationEventPublisher events;

    public record Refresh(Long userId, Long noteId, boolean like) {}
    record Row(long id, String eventId, Refresh key, String destination, String body, int attempts) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String eventId, Refresh key, String destination, String body) {
        int written = jdbc.update("""
                INSERT INTO t_note_interaction_outbox(event_id,user_id,note_id,is_like,destination,body)
                VALUES (?,?,?,?,?,?)
                """, eventId, key.userId(), key.noteId(), key.like(), destination, body);
        if (written != 1) throw new IllegalStateException("Interaction event missing");
    }

    @Scheduled(fixedDelayString = "${bluenote.interactions.poll-ms:500}")
    public void relay() {
        for (int i = 0; i < 32; i++) {
            if (!Boolean.TRUE.equals(transactions.execute(tx -> deliverNext()))) return;
        }
    }

    boolean deliverNext() {
        // 未解决的前序事件仅阻塞同一用户对同一笔记的同类操作。
        List<Row> rows = jdbc.query("""
                SELECT id,event_id,user_id,note_id,is_like,destination,body,attempts
                  FROM t_note_interaction_outbox o
                 WHERE attempts < 10 AND next_retry_time <= CURRENT_TIMESTAMP
                   AND NOT EXISTS (
                       SELECT 1 FROM t_note_interaction_outbox p
                        WHERE p.user_id=o.user_id AND p.note_id=o.note_id
                          AND p.is_like=o.is_like AND p.id<o.id)
                 ORDER BY id LIMIT 1 FOR UPDATE OF o SKIP LOCKED
                """, (rs, i) -> new Row(rs.getLong("id"), rs.getString("event_id"),
                new Refresh(rs.getLong("user_id"), rs.getLong("note_id"), rs.getBoolean("is_like")),
                rs.getString("destination"), rs.getString("body"), rs.getInt("attempts")));
        if (rows.isEmpty()) return false;
        deliver(rows.getFirst());
        return true;
    }

    void deliver(Row row) {
        try {
            SendResult result = mq.syncSendOrderly(row.destination(),
                    MessageBuilder.withPayload(row.body()).build(), row.key().userId().toString(), 3000L);
            if (result == null || result.getSendStatus() != SendStatus.SEND_OK) {
                throw new IllegalStateException("Missing broker confirmation");
            }
            // 修复提交后、缓存刷新前进程退出的窗口。失败时下次重投由计数端去重。
            events.publishEvent(row.key());
        } catch (RuntimeException e) {
            int n = row.attempts() + 1;
            jdbc.update("""
                    UPDATE t_note_interaction_outbox SET attempts=?,
                    next_retry_time=CURRENT_TIMESTAMP + (? * INTERVAL '1 second') WHERE id=?
                    """, n, Math.min(300, 1 << n), row.id());
            log.error("互动事件待补发 eventId={} attempts={} paused={} error={}",
                    row.eventId(), n, n >= 10, e.getClass().getSimpleName());
            return;
        }
        jdbc.update("DELETE FROM t_note_interaction_outbox WHERE id=?", row.id());
    }
}
