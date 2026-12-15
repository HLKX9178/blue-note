# Bluenote

Bluenote 是一个用 Java 和 Spring Cloud Alibaba 实现的内容社区后端。用户可以发布图文和视频笔记、搜索内容、评论、关注作者，也能将自己的笔记改为私密。项目把笔记元数据、正文、搜索索引和互动计数拆到不同服务中，重点处理跨服务写入的确认、重试和可见性。

[核心流程](#核心流程) · [本地运行](#本地运行) · [接口验证](#接口验证) · [已有环境升级](#已有环境升级互动链路) · [模块文档](#模块文档索引)

> **升级提示**　已有数据库需要先建互动发件表和去重表，再升级计数与笔记服务。首次使用空库时，仓库的 PostgreSQL 初始化入口已包含这两张表。不要在已有数据的库中重新导入种子数据。

## 核心流程

### 发布一篇笔记

正文非空时，笔记服务先发送 RocketMQ 事务消息。本地事务写入 PostgreSQL 元数据后，KV 服务才可以消费消息并写入 ScyllaDB。发起请求的客户端需要区分以下结果。

| 客户端收到的结果 | 服务端状态 | 建议操作 |
| --- | --- | --- |
| 成功并返回笔记 ID | 元数据已经提交，正文可能仍在写入 | 用该 ID 查询详情 |
| `NOTE-20001` | 发布失败，例如本地事务明确回滚 | 修正失败原因再提交 |
| `NOTE-20012` 和笔记 ID | 发布结果尚不能确认 | 保留 ID 并稍后重查，避免自动重复发布 |
| 详情返回 `NOTE-20013` | 元数据显示有正文，KV 暂未返回正文 | 延迟刷新。持续失败时排查 KV 消费和存储 |

正文为空时直接写入元数据。详情查询在读取 Caffeine 或 Redis 内容前核对数据库中的当前权限。作者首页缓存与搜索结果会批量复核公开状态，降低私密内容在旧缓存和旧索引中继续展示的风险。代价是多一次数据库读取，ES 的分页和总命中数也可能暂时滞后。

[发布与查询实现](bluenote-note/bluenote-note-biz/src/main/java/com/han/note/service/impl/NoteServiceImpl.java) · [事务消息回查](bluenote-note/bluenote-note-biz/src/main/java/com/han/note/listener/PublishNote2DBLocalTransactionListener.java) · [搜索过滤](bluenote-search/src/main/java/com/han/search/service/impl/NoteServiceImpl.java)

### 一次点赞如何计数

```mermaid
flowchart TD
  A["点赞、收藏或取消"] --> B{"关系状态变化？"}
  B -- "否" --> C["返回已有状态，不产生计数事件"]
  B -- "是" --> D["同一事务提交关系与发件记录"]
  D --> E["刷新位图和最近列表"]
  D --> F["定时领取并投递事件"]
  F --> G{"收到发送确认并完成缓存刷新？"}
  G -- "否" --> H["保留记录，退避重试"]
  G -- "是" --> I["删除已处理的发件记录"]
  F --> J["RocketMQ 投递给计数服务"]
  J --> K{"事件 ID 首次入库？"}
  K -- "是" --> L["同一事务提交去重记录和两项计数"]
  K -- "否" --> M["跳过重复增量"]
  L --> N["失效笔记和作者计数缓存"]
  M --> N
```

关系写入依靠 PostgreSQL 唯一键和条件更新。接口成功后，互动关系已经落库，展示计数允许短暂滞后。发送确认丢失、进程中断或缓存刷新失败都可能触发重投，计数服务按同一 `eventId` 去重。该流程覆盖笔记的点赞、收藏及取消操作。评论、关注和发布计数各自使用独立链路。

[待发事件处理](bluenote-note/bluenote-note-biz/src/main/java/com/han/note/service/impl/InteractionOutbox.java) · [消费去重](bluenote-count/bluenote-count-biz/src/main/java/com/han/count/consumer/InteractionCounts.java) · [迁移脚本](docs/sql/t_note_interaction_outbox.sql)

## 技术栈

| 类别 | 技术 | 版本 |
|------|------|------|
| 语言 | Java | JDK 25 |
| 框架 | Spring Boot + Spring Cloud + Spring Cloud Alibaba | 4.1.0 / 2025.1.2 / 2025.1.0.0 |
| 构建 | Maven (多模块) | 3.9+ |
| 网关 | Spring Cloud Gateway (WebFlux) | - |
| 注册中心 | Nacos | 3.1.1（与 Spring Cloud Alibaba 管理的客户端版本对齐） |
| ORM | MyBatis-Plus | 3.5.16 |
| 数据库 | PostgreSQL | 16 |
| 缓存 | Redis (Lettuce) + Caffeine (L1 本地) | Caffeine 3.2.2 |
| 消息队列 | Apache RocketMQ | 5.3.1 |
| 搜索引擎 | Elasticsearch + ik 分词 | 9.4.3 |
| KV 存储 | ScyllaDB | - |
| 对象存储 | AWS S3 SDK (兼容 S3) / 腾讯云 COS | - |
| 分布式 ID | CoSId (Redis 分发链式号段) | 3.2.0 |
| 任务调度 | PowerJob Worker | 5.1.2 |
| 认证 | JJWT HS256 + Spring Security | 0.13.0 |
| 容器化 | Docker (多阶段构建, JRE 25 Alpine) | - |

## 服务与端口

项目按业务拆分为 12 个可启动服务。下表采用仓库 `application.yml` 中的默认端口，实际部署以运行配置为准。

| 分组 | 服务及默认端口 | 入口 |
| --- | --- | --- |
| 网关 | gateway 8000 | 客户端统一入口 |
| 账号与文件 | auth 8080、oss 8081、user 8082 | 网关转发 |
| 内容与互动 | note 8085、user-relation 8086、comment 8090 | 网关转发 |
| 内部依赖 | kv 8083、distributed-id-generator 8084、count 8087、search 8089 | 内部调用、消息消费 |
| 数据校准 | data-align 8088 | PowerJob 调度 |

[网关路由](bluenote-gateway/src/main/resources/application.yml) 会去掉 URL 的第一个服务前缀。例如网关请求 `POST /note/note/detail` 转发到笔记服务的 `POST /note/detail`。当前默认路由未将搜索、计数等内部接口暴露给客户端。

## 对外 API

| 路径 | 服务 | 说明 |
|------|------|------|
| `/auth/**` | bluenote-auth | 登录/注册/改密/登出 |
| `/oss/**` | bluenote-oss | 文件上传 |
| `/user/**` | bluenote-user | 用户资料 |
| `/note/**` | bluenote-note | 笔记发布/点赞/收藏 |
| `/relation/**` | bluenote-user-relation | 关注/取关 |
| `/comment/**` | bluenote-comment | 评论互动 |

## 本地运行

### 先验证编译

在仓库根目录使用 JDK 25 和 Maven 3.9 以上版本。首次构建需要访问依赖仓库。只验证构建和下列单元测试时，无需启动中间件。

```bash
java -version
mvn -version
mvn -DskipTests test-compile
```

以下命令仅运行认证日志、校验、笔记可见性、事务结果、发件重试和计数去重相关测试。`-am` 会一起构建所需的本地模块。

```bash
mvn -pl :bluenote-auth,:bluenote-note-biz,:bluenote-count-biz -am test "-Dtest=ApiOperationLogAspectTest,GlobalExceptionHandlerTest,NoteReliabilityTest,InteractionOutboxTest,InteractionCountsTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

### 启动开发环境

1. **准备中间件。** 按[本地中间件说明](deploy/local/README.md)准备 Redis Roaring 模块、Elasticsearch IK 插件和宿主机参数。执行下面的 Compose 命令并检查容器状态。Compose 只启动中间件，Java 服务另行运行。
2. **初始化存储。** 空库按本地说明运行 [PostgreSQL 初始化入口](deploy/local/postgres/init.sql)，再创建 ScyllaDB 的 keyspace 和正文表、ES 索引、Nacos 命名空间及对象存储桶。已有库直接查看[升级步骤](#已有环境升级互动链路)。需要定时对账时，另行配置 [PowerJob 任务](docs/powerjob-data-align-console-setup.md)。
3. **配置服务。** 各启动模块默认使用 `dev`。在对应的 `src/main/resources` 中将 `application-dev.yml.example` 复制为 `application-dev.yml`，按实际部署填写连接信息。核对认证服务和网关使用的 JWT 配置。验证码登录需要可用的短信服务。请勿提交本地凭据。
4. **启动应用。** 在 IDE 中导入根 `pom.xml`。先启动分布式 ID、KV、计数、用户等依赖服务，再启动认证、笔记、对象存储、评论及用户关系服务，按需启用搜索和对账，最后启动网关。检查 Nacos 注册情况。若中间件和应用在同一主机上运行，注意 Nacos 的宿主机映射端口可能与 auth 的 8080 冲突。

```bash
podman-compose -f podman-compose.yml up -d
podman-compose -f podman-compose.yml ps
```

使用命令行启动单个服务时，先将依赖模块安装到本地 Maven 仓库。以网关为例，在根目录执行下列命令。

```bash
mvn -pl :bluenote-gateway -am install -DskipTests
mvn -pl :bluenote-gateway spring-boot:run
```

更多部署入口见 [Compose 配置](podman-compose.yml)、[ES 初始化说明](scripts/es-index/README.md) 和 [网关 Dockerfile](bluenote-gateway/Dockerfile)。

## 接口验证

打开 [HTTP Client 说明](http/README.md)，选择 `gateway` 环境。先用 [认证请求](http/bluenote-auth.http) 获取令牌，再按 [笔记用例](http/bluenote-note.http) 逐项测试。使用测试账号和新生成的笔记 ID，避免修改已有笔记。

| 验证场景 | 操作与预期结果 |
| --- | --- |
| 发布和详情 | 用账号 A 发布一篇带正文的图文笔记，保存返回的 ID。详情最终应与提交内容一致。 |
| 互动去重 | 账号 B 对同一笔记连续点赞两次，第二次返回 `NOTE-20008`，计数最终只增加一次。取消后恢复原值。 |
| 私密可见性 | 先让 B 查看公开详情以填充缓存。A 将笔记设为仅自己可见后，B 再查详情应收到 `NOTE-20003`，公开列表与搜索结果不应再展示它。 |
| 日志 | 使用虚构的无效登录参数。检查响应和操作日志中没有回显密码、验证码或完整令牌。 |

操作日志只记录操作描述、类名、方法、耗时和是否正常返回。分布式 ID 采用 [CoSId Redis 链式号段](bluenote-distributed-id-generator/bluenote-distributed-id-generator-biz/src/main/resources/application.yml)，本地预取号段可能造成空号，不能用 ID 差值计算业务数量。

### 已有环境升级互动链路

1. 暂停笔记点赞、收藏和取消写入，排空旧版关系消息和计数消息，包括重试队列及批处理缓冲。处理旧死信并核对计数。不要混用新旧写入端。
2. 执行 [t_note_interaction_outbox.sql](docs/sql/t_note_interaction_outbox.sql)。分库部署时，发件表与笔记关系同库，收件表与两张计数表同库。空库使用新版初始化入口时已经执行该脚本。
3. 先升级计数服务，再升级全部笔记实例，确认表和定时任务可用后恢复写入。回滚前同样暂停写入和排空新事件，保留去重记录。

笔记服务每轮最多处理 32 条，轮询间隔由 `bluenote.interactions.poll-ms` 控制，默认 500 毫秒。每次事务只锁一条记录，收到 MQ 成功确认并完成缓存刷新后删除。投递或缓存刷新失败时按指数退避，最多间隔 300 秒。第 10 次失败后暂停该条及同一用户、笔记、互动类型的后续消息。排查时查看事件 ID 和时间，避免把正文打到日志。

~~~sql
SELECT id, event_id, attempts, next_retry_time, created_at
FROM t_note_interaction_outbox WHERE attempts >= 10 ORDER BY id;

-- 排除故障后仅恢复核对过的那一条，保留原事件 ID。
UPDATE t_note_interaction_outbox
SET attempts = 0, next_retry_time = CURRENT_TIMESTAMP
WHERE event_id = '<待恢复的事件 ID>' AND attempts >= 10;
~~~

计数服务在同一事务写入去重记录、笔记计数和作者计数，提交后失效 Redis。消费异常交给 RocketMQ 重试。需监控消费积压和死信，保留去重记录覆盖全部可重放时间。积压恢复后再做一次对账，避免延迟增量与对账结果叠加。

## 模块文档索引

| 模块 | README | 详细设计 |
|------|--------|----------|
| bluenote-framework（公共模块与 starter） | [README](bluenote-framework/README.md) | [DESIGN](bluenote-framework/DESIGN.md) |
| bluenote-gateway 网关 | [README](bluenote-gateway/README.md) | [DESIGN](bluenote-gateway/DESIGN.md) |
| bluenote-auth 认证 | [README](bluenote-auth/README.md) | [DESIGN](bluenote-auth/DESIGN.md) |
| bluenote-user 用户 | [README](bluenote-user/README.md) | [DESIGN](bluenote-user/DESIGN.md) |
| bluenote-oss 对象存储 | [README](bluenote-oss/README.md) | [DESIGN](bluenote-oss/DESIGN.md) |
| bluenote-note 笔记 | [README](bluenote-note/README.md) | [DESIGN](bluenote-note/bluenote-note-biz/DESIGN.md) |
| bluenote-comment 评论 | [README](bluenote-comment/README.md) | [DESIGN](bluenote-comment/DESIGN.md) |
| bluenote-user-relation 用户关系 | [README](bluenote-user-relation/README.md) | [DESIGN](bluenote-user-relation/DESIGN.md) |
| bluenote-count 计数 | [README](bluenote-count/README.md) | [DESIGN](bluenote-count/DESIGN.md) |
| bluenote-search 搜索 | [README](bluenote-search/README.md) | [DESIGN](bluenote-search/DESIGN.md) |
| bluenote-kv KV 存储 | [README](bluenote-kv/README.md) | [DESIGN](bluenote-kv/DESIGN.md) |
| bluenote-distributed-id-generator 分布式 ID | [README](bluenote-distributed-id-generator/README.md) | [DESIGN](bluenote-distributed-id-generator/DESIGN.md) |
| bluenote-data-align 数据对齐 | [README](bluenote-data-align/README.md) | [DESIGN](bluenote-data-align/DESIGN.md) |
