# bluenote-count

计数服务，端口 **8087**。负责笔记/用户维度计数（点赞、收藏、评论、粉丝、关注、笔记数）的维护与查询，`t_note_count`、`t_user_count` 和互动去重表的唯一属主。**仅内网 RPC，不经网关**。

模块分为 `bluenote-count-api`（契约）与 `bluenote-count-biz`（实现）。启动类：`BluenoteCountApplication`。

## API 契约（bluenote-count-api）

`api/CountHttpApi.java`，全部 `@PostExchange`，`SERVICE_NAME = "bluenote-count"`：

| 方法 | 路径 | 说明 |
|------|------|------|
| findById | `POST /count/note/findById` | 单笔记计数（likeTotal/collectTotal/commentTotal） |
| 批量 | `POST /count/notes/data` | 批量笔记计数（FindNoteCountsByIdsReqDTO{noteIds}） |
| 批量 | `POST /count/user/data` | 用户计数（fansTotal/followingTotal/noteTotal/likeTotal/collectTotal） |

## 关键设计

- **笔记点赞和收藏** 直接消费源事件。带 eventId 的消息在一次本地事务中登记去重记录、增减笔记和作者计数。提交后删除两种缓存。重投已处理事件只重试失效缓存。参见[升级顺序](../README.md#已有环境升级互动链路)。
- **旧消息** 缺少 eventId 时才沿用原有 Reactor 批处理及转发落库流程。升级前需排空这些消息。关注、粉丝等其他计数链路保持原逻辑。
- **查询**：Redis Hash → PG → 0 兜底回填；批量走 Pipeline；随机 TTL（1h + 0~4h）
- **漂移纠偏**：计数漂移由 bluenote-data-align 每日凌晨对齐（本服务不负责修复）

## 数据库表

`t_note_count`、`t_user_count`、`t_note_interaction_inbox`（DDL 见 `docs/sql/`）。

## Redis Key

| Key | 说明 |
|-----|------|
| `bluenote:count:count:note:{noteId}` | Hash：likeTotal/collectTotal/commentTotal |
| `bluenote:count:count:user:{userId}` | Hash：fansTotal/followingTotal/noteTotal/likeTotal/collectTotal |

## RocketMQ

**消费**（与业务服务落库消费者并行）：

| Topic | 说明 |
|-------|------|
| `FollowUnfollowTopic` | 关注/取关事件 |
| `LikeUnlikeTopic` | 笔记点赞事件 |
| `CollectUnCollectTopic` | 笔记收藏事件 |
| `NoteOperateTopic` | 笔记发布/删除事件 |
| `CommentCountChangedTopic` | 评论数变更事件 |

**生产**（转发落库）：

| Topic | 说明 |
|-------|------|
| `CountFans2DBTopic` / `CountFollowing2DBTopic` | 粉丝/关注计数落库 |
| `CountNoteLike2DBTopic` / `CountNoteCollect2DBTopic` | 旧版点赞/收藏计数落库 |
| `CountNoteComment2DBTopic` | 评论计数落库 |

## 关键类

- controller：`CountController`
- service：`CountQueryServiceImpl`（笔记单查）、`UserCountQueryServiceImpl`
- consumer：11 个（`CountNoteLikeConsumer`/`CountNoteCollectConsumer`/`CountFansConsumer`/`CountFollowingConsumer`/`CountNoteCommentConsumer` 聚合 + 对应 `*2DBConsumer` 落库 + `CountNotePublishConsumer` 直写）
- util 聚合器：`FansCountAggregator`、`NoteLikeCountAggregator`、`NoteCollectCountAggregator`、`NoteCommentCountAggregator`、`FollowUnfollowSourceParser`

## 配置要点

- `application.yml`：端口 8087、虚拟线程
- `application-dev.yml.example`：PG、Redis、RocketMQ（多个 consumer group）
