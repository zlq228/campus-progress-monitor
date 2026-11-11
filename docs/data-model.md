> 实现进度：公共前后端、持久化、调度和小红书、阿里、快手、华为四个平台 Adapter 已实现，并完成已授权账号的读取验证。当前行为见 [平台接入说明](platform-integration.md)和[实现验证记录](implementation-verification.md)；下文的示意接口保留设计依据，以实际源码为准。

# 数据模型

本文件描述已使用的 SQLite 结构。初始迁移位于 backend/src/main/resources/db/V001__initial.sql，带版本与校验和。除 platforms.id 使用稳定平台键，其余主键采用 UUID 字符串；时间在数据库存 UTC epoch milliseconds，HTTP 返回 ISO 8601 UTC，页面按用户时区显示。原始状态与规范化结果分别保存。JSON 使用 TEXT，不把平台原始响应整包写入业务表。

DDL 设计见 [schema-design.sql](database/schema-design.sql)，是设计附件；程序执行独立的版本化迁移，不直接运行此附件。

```mermaid
erDiagram
    platforms ||--o{ applications : contains
    platforms ||--o{ check_runs : schedules
    platforms ||--o{ login_sessions : opens
    applications ||--o{ application_observations : records
    applications o|--o{ change_events : changes
    check_runs ||--o{ application_observations : observes
    change_events ||--o{ notification_deliveries : dispatches
```

## 表与字段

### platforms：平台与调度

`id`：xiaohongshu / alibaba / kuaishou / huawei；`display_name`；`adapter_version`；`availability`：NOT_IMPLEMENTED / AVAILABLE；`enabled`；`record_url`；`interval_seconds` 默认 3600；`auth_state`：UNKNOWN / VALID / LOGIN_REQUIRED；`check_health`：NEVER / OK / PARTIAL / ERROR；`initial_sync_completed`；`next_check_at`；`last_attempt_at`；`last_success_at`（最近完整成功）；`last_error_code`；`created_at`、`updated_at`。

浏览器配置路径从平台键与受控数据目录派生，不允许 HTTP 客户端传入任意文件路径。尚无 Adapter 的平台显示未接入，不创建假成功时间，也不能进入调度。

### applications：当前投递

`id`；`platform_id`；`source_application_id`；`company`；`position`；`recruitment_batch`（可空）；`detail_url`；`raw_status`；`recruitment_status`：IN_PROGRESS / OFFERED / FAILED / WITHDRAWN / CANCELLED / ENDED / UNKNOWN；`stage`：SCREENING / ASSESSMENT / INTERVIEW / OFFER / OTHER / UNKNOWN；`round`（可空）；`monitoring_status`：MONITORING / STOPPED；`stop_reason`（可空）；`verification_state`：CURRENT / MISSING / UNMAPPED；`version`；`fingerprint`；`current_snapshot_json`；`first_seen_at`；`last_observed_at`；`last_changed_at`；`ended_at`（发现结束时间，可空）。

唯一键 `(platform_id, source_application_id)`。不使用公司名、岗位名或阶段作为唯一键。不根据招聘阶段排序决定监控资格；OFFERED + MONITORING 是正常组合。FAILED/WITHDRAWN/CANCELLED 的已监控记录转 STOPPED。缺失与未映射不改写成失败。Offer 后所有站点可见变化继续按同一机制处理。

### check_runs：检查任务

`id`；`platform_id`；`trigger`：SCHEDULED / MANUAL / LOGIN_RECOVERED / RETRY；`status`：QUEUED / RUNNING / SUCCEEDED / PARTIAL / LOGIN_REQUIRED / FAILED / INTERRUPTED；`attempt`；`created_at`；`started_at`；`finished_at`；`observed_count`；`changed_count`；`error_code`；`safe_error_message`。

使用部分唯一索引限制同平台只能有一条 QUEUED/RUNNING 任务。创建任务时由事务保证唯一，内存队列只是执行机制；进程重启先处理遗留 RUNNING，再将未执行 QUEUED 任务按规则重建或标为中断，不丢失状态。该索引不替代同平台登录与检查互斥，后者由统一命令入口和 worker 管理。

### application_observations：有效基线与变化快照

`id`；`application_id`；`check_run_id`；`application_version`；`fingerprint`；`snapshot_json`；`observed_at`；`source_updated_at`（可空）。唯一键 `(application_id, application_version)`。首次有效观察存一份基线，以后仅在有意义字段变化时追加；没变化只更新 applications.last_observed_at，不每小时复制整份数据。

snapshot_json 的公共字段：rawStatus、recruitmentStatus、stage、round、arrangements（开始时间、地点、线上/线下等，均允许未提供）、deadline、sourceUpdatedAt。用于比较的字段不包含 observedAt、随机令牌或页面排序。展示字段变动的 diff 由公共字段产生，平台特有补充信息有长度限制，不放身份令牌。

### change_events：变化与网页未读

`id`；`platform_id`；`application_id`（平台检查异常事件可空）；`check_run_id`（可空）；`application_version`（平台事件可空）；`type`：PROGRESS_CHANGED / APPLICATION_FAILED / OFFER_CHANGED / APPLICATION_ENDED / NEW_APPLICATION / PLATFORM_ATTENTION；`before_json`（新发现可空）；`after_json`（平台异常可空）；`changed_fields_json`；`title`；`summary`；`occurred_at`（发现时间）；`source_updated_at`（可空）；`read_at`（可空）；`dedup_key`（唯一）。

投递事件 dedup_key 使用申请 ID 与新版本；不同版本的相同指纹不被去重。平台异常使用平台、错误类别与本次故障周期生成键，恢复后再次发生可以新建事件。读取详情不自动标记已读；用户显式标记后更新 read_at，避免打开页面就丢掉未读提示。

### notification_deliveries：系统通知待办

`id`；`event_id`；`channel`：MACOS；`status`：PENDING / SENDING / SENT / RETRY / FAILED / DISABLED；`attempt_count`；`next_attempt_at`；`lease_until`（可空）；`last_error_code`；`sent_at`（可空）；`created_at`。唯一键 `(event_id, channel)`。

事件是事实和网页提示，派发是外部副作用；不把两者合成一个布尔字段。应用停止监控不删除待办。read_at 与发送成功独立，网页已读不伪装成系统通知已送达。SENT 表示系统调用已接受，不是用户实际看见。

### login_sessions：人工登录会话

`id`；`platform_id`；`status`：OPENING / WAITING_USER / VERIFYING / SUCCEEDED / CANCELLED / EXPIRED / FAILED；`created_at`；`expires_at`；`finished_at`；`safe_message`。不存二维码图像、用户密码、验证码或 Cookie。每个平台最多一个未结束登录会话。重启后遗留会话标为 EXPIRED。

### schema_migrations：结构版本

`version`（主键）；`checksum`；`applied_at`。后续实现有序执行未应用 SQL，不悄悄修改已应用文件，不在初始化骨架阶段创建业务数据库。

## 索引与查询

- applications `(monitoring_status, last_changed_at DESC, id)`：主表与历史稳定排序；`(platform_id, source_application_id)` 唯一。
- observations `(application_id, application_version)` 唯一：详情时间线。
- events `(read_at, occurred_at DESC, id)`、`(application_id, occurred_at DESC, id)`：未读与历史；dedup_key 唯一。
- deliveries `(status, next_attempt_at)`：派发扫描，`(event_id, channel)` 唯一。
- check_runs `(platform_id, created_at DESC)` 与同平台活动任务的部分唯一索引。

页面每页默认 20、最大 100。第一版有限数据量可用页码分页，所有排序追加 id 作为稳定次序；轮询时列表变化可能跨页移动，前端不能假定页码快照永久不变。

## 事务与故障恢复

一个投递观察的当前状态、版本快照、变化事件和通知待办在同一事务提交；某事务失败整体回滚。采集后按平台的一批校验结果可在一次短事务内提交，数量大时分批并记录已处理情况，不把失败批次报告为完整成功。新版本检查和唯一约束共同避免重复提交。

检查状态与登录状态是平台维度，不能将平台登录失效写成每条申请失败。未读统计直接查 events，不能仅关联监控中投递；否则历史中的失败通知会漏掉。保留投递历史，不提供当前范围外的自动清理或删除功能。数据库写入失败时不得先发送进度通知。

检查日志到期清理仅删除未被有效快照或变化事件引用的旧 check_runs；被历史引用的任务保留精简元数据，防止 30 天清理与永久投递历史的外键约束冲突。

实际官网只有“已结束”而未说明失败、撤回或取消原因时，使用 ENDED 保留其含义，通知并归档，不伪造失败原因。源节点以 progressNodes 附加在规范化快照中，只包含官网步骤的名称、状态和时间，不保存 Cookie 或原始响应。

小红书志愿范围修正：V002 增加 applications.monitor_eligible（0/1，默认1）。是否属于当前关注范围与是否失败分别保存；已导入的未开始志愿将 eligibility 置0，从主表与监控统计排除，不写成失败或结束。后续激活可恢复为1。V001校验和保持不变，按版本顺序迁移。
