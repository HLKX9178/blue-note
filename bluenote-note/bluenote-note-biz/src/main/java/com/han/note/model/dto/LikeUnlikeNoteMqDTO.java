package com.han.note.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 笔记点赞 / 取消点赞 MQ 消息体.
 *
 * <p>新消息用于通知计数服务，关系已在本地事务中提交。重投保留相同 eventId。
 *
 * @author han
 * @date 2026/07/11
 * @since 0.0.1
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LikeUnlikeNoteMqDTO {

    /** 关系和事件同事务写入。旧消息没有此字段。 */
    private String eventId;

    /** 操作用户 ID */
    private Long userId;

    /** 笔记 ID */
    private Long noteId;

    /** 操作类型：1 点赞 / 0 取消点赞 */
    private Integer type;

    /** 操作时间 */
    private LocalDateTime createTime;

    /** 笔记发布者 ID（供计数服务更新用户维度获赞数） */
    private Long noteCreatorId;
}
