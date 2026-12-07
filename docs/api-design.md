> 实现进度：公共前后端、持久化、调度和小红书、阿里、快手、华为四个平台 Adapter 已实现，并完成已授权账号的读取验证。当前行为见 [平台接入说明](platform-integration.md)和[实现验证记录](implementation-verification.md)；下文的示意接口保留设计依据，以实际源码为准。

# HTTP 接口设计

机器可读契约见 [OpenAPI](api/openapi.yaml)。下面接口已在代码中实现，小红书、阿里、快手、华为均可发起登录与检查。URL 前缀 `/api/v1`，本机同源使用；正常查询直接返回资源，列表统一 `items/page/pageSize/total`，错误采用 Problem Details 形状。UUID 在接口中为字符串，平台键为固定小写标识，时间为 ISO 8601 UTC。

## 接口清单

| 方法与路径 | 用途 | 结果 |
| --- | --- | --- |
| GET /system/health | 进程健康 | status、phase；不说明采集健康 |
| GET /dashboard | 主表数量、Offer 数量、历史数量、未读与需处理平台数 | 200；不需要访问官网 |
| GET /platforms | 四个平台的接入、登录、最近检查、下一次计划 | 未接入不显示伪造成功 |
| POST /platforms/{platformId}/checks | 提交一次人工检查 | 202 + checkRunId；重复活动任务返回同一 ID |
| GET /check-runs/{checkRunId} | 查看异步检查结果 | 不轮询官网 |
| POST /platforms/{platformId}/login-sessions | 打开官网人工登录窗口 | 202 + loginSession；不接收密码 |
| GET /login-sessions/{loginSessionId} | 获取本次登录进展 | 状态与可操作提示 |
| POST /login-sessions/{loginSessionId}/verify | 用户点击“我已登录”后提交校验 | 202，登录会话进入验证，不同步阻塞 |
| POST /login-sessions/{loginSessionId}/cancel | 取消本次窗口 | 200，已结束则返回现状；不删除浏览器配置 |
| GET /applications | 按 MONITORING/STOPPED、平台、关键词、招聘状态查询 | 页码分页；不访问官网 |
| GET /applications/{applicationId} | 当前或历史申请详情及快照时间线 | 已停止记录仍可读 |
| GET /applications/{applicationId}/observations | 分页读取完整时间线 | 详情初次返回第一页，后续按页加载 |
| GET /events | 变化通知列表，可筛未读、平台、申请 | 已失败记录的事件仍返回 |
| PUT /events/{eventId}/read | 显式标记已读 | 幂等，200 返回事件 |
| POST /events/read-all | 标记截至指定时间的当前已有事件已读 | 返回 changedCount；新到事件不被误读 |

首页“检查所有平台”复用 `POST /platforms/{platformId}/checks` 为全部可用并启用的平台提交任务，并用 `GET /check-runs/{checkRunId}` 分别跟踪；不受列表筛选影响。提交或执行失败只影响该平台，其他任务继续。没有新增批量采集端点或改变官网调用规则。

第一版不提供任意 URL 采集、上传脚本、修改官网申请、删除历史或远程凭据接口。检查与登录通过 POST 发起，GET 绝不打开浏览器或触发官网请求。

## 关键返回语义

Application 将 rawStatus、recruitmentStatus、stage、round、monitoringStatus、verificationState 分开。lastObservedAt 表示成功读到该申请的时间，lastChangedAt 表示最近有意义变化，官网时间可空；不能用每次看板刷新时间代替。

检查提交采用异步模型，立即返回 `{"checkRunId":"...","status":"QUEUED"}`。页面通过 check-runs 读执行结果。PLATFORM_BUSY（正在登录）、PLATFORM_NOT_IMPLEMENTED（尚无 Adapter）返回 409；一分钟冷却和队列限流返回 429 与 Retry-After。已有活动检查不是错误，返回该任务。网络类临时故障在同一checkRun内有限重试，等待时status=QUEUED、attempt=1或2，message返回安全的等待说明；恢复成功后errorCode与message清空。官网401为LOGIN_REQUIRED，403为VERIFICATION_REQUIRED，429为RATE_LIMITED，超时为NETWORK_TIMEOUT，连接中断为NETWORK_ERROR，服务临时不可用为SOURCE_UNAVAILABLE；这些是异步检查资源的错误码，并非本机HTTP响应状态。

登录验证不把用户“我已登录”的点击当作认证成功，必须由 Adapter 验证页面身份与投递入口。验证任务同时创建可查询的LOGIN_RECOVERED检查记录，成功读取的同一批结果直接保存并更新健康状态，避免验证后重复访问官网。客户端分别呈现登录状态和读取结果；完整读取成功清除旧错误，部分或失败保留相应提示。平台资源新增lastErrorMessage，仅返回经过限定的安全错误文案。

## 错误

```json
{
  "type": "about:blank",
  "title": "当前平台正在等待登录",
  "status": 409,
  "code": "PLATFORM_BUSY",
  "detail": "请完成或取消当前登录后再检查。",
  "traceId": "本机排查标识"
}
```

code 是稳定程序标识，title/detail 给用户看，不带 Cookie、私有响应、文件系统堆栈或浏览器令牌。400 输入错误，404 资源不存在，409 操作冲突，429 限流，500 本机存储等错误，503 程序正在关闭或 worker 不可用。业务异步任务执行失败反映在任务资源中，GET 任务本身仍可 200。

## 刷新和一致性

看板可见时每 15 秒更新本机统计、平台状态、当前列表和未读；不可见时暂停普通轮询，恢复可见立即刷新。活动检查和登录会话每 2 秒轮询各自资源，结束或离开页面即清理。请求取消只取消 HTTP 等待，不取消后台任务。页面必须丢弃旧筛选请求的迟到响应。

已读操作成功后重新拉取未读统计；“全部已读”传入页面最后看到的 cutoff，避免把提交瞬间新增的事件也读掉。新事件在停止监控后仍可查询。接口返回校验和页面状态转换需按真实 API 验证，不能只用前端模拟数据作为验收。

申请详情中的 observations 是第一页时间线，后续按 observations 接口分页加载，不截断用户可查看的完整历史。来源更新时间只是来源元数据，单独变化而流程字段未变时不构成进度变化。
