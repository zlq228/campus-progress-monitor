> 实现进度：公共前后端、持久化、调度和小红书、阿里、快手、华为四个平台 Adapter 已实现，并完成已授权账号的读取验证。当前行为见 [平台接入说明](platform-integration.md)和[实现验证记录](implementation-verification.md)；下文的示意接口保留设计依据，以实际源码为准。

# 整体架构与方案选型

## 运行方式

用户启动 Java 程序，用浏览器打开本机地址。Java 进程提供静态页面、HTTP 查询与命令入口，并在后台调度各平台检查；Playwright 启动受控浏览器读取个人记录。关闭看板不停止后台检查，退出 Java 或电脑休眠则停止工作。程序唤醒后仅查询当前状态，无法还原离线期间官网未保留的中间变化。

```mermaid
flowchart TB
  UI[Vue 网页：监控中 / 通知 / 平台] --> HTTP[Spring Boot HTTP 入口]
  TIMER[每小时调度] --> COMMAND[检查与登录任务编排]
  HTTP --> COMMAND
  COMMAND --> WORKER[单线程 BrowserWorker]
  WORKER --> ADAPTER[平台 Adapter：先小红书]
  ADAPTER --> CONTEXT[专用浏览器配置与官网页面]
  ADAPTER --> OBS[已校验的申请观察结果]
  OBS --> POLICY[监控资格 / 变化比较 / 停止规则]
  POLICY --> DB[(SQLite：进度 / 历史 / 事件 / 通知待办)]
  DB --> QUERY[查询投影]
  QUERY --> HTTP
  DB --> NOTIFY[后台通知派发]
  NOTIFY --> MAC[macOS 桌面通知]
```

网络请求与浏览器访问不在数据库事务中执行。完成采集后，在一个短事务中更新记录、历史与待通知项；提交后再发系统通知。

## 技术选择

| 层次 | 方案 | 为什么适合当前规模 |
| --- | --- | --- |
| 后端语言 | Java 17 | 用户指定 Java，本机已安装 17；不要求为了启动项目升级 JDK |
| 主框架 | Spring Boot 3.5.16 / Maven | 一个进程完成 HTTP、配置、调度、依赖装配与打包，不拆微服务 |
| 采集 | Playwright Java | 官方 Java 绑定支持动态页面和持久化浏览器；不另起 Python/Node 采集服务 |
| 数据 | SQLite + Spring JDBC | 本机单用户，不要求安装数据库；直接控制短事务和唯一约束，无需 ORM 方言适配 |
| 页面 | Vue 3 + TypeScript + Vite | 列表、未读提示和详情联动；普通浏览器 HTML 页面，无需 SSR 或 Electron |
| 页面刷新 | 可见时每 15 秒读本机接口 | 不增加官网访问频率；没有必要引入 WebSocket |
| 定时执行 | Spring 调度器每分钟扫描到期平台 | 每平台约一小时；重启和唤醒时补查；不需要 Quartz、Redis 或分布式队列 |
| 通知 | macOS 本地通知 Adapter | 看板关闭仍可提示；网页未读记录作为可靠补充 |

本机单用户会产生有限记录，主要成本来自浏览器会话和网站维护，不来自数据库吞吐。只有出现经过测量的资源瓶颈才扩展并行度。

## 代码组织

一个 Maven 后端模块，不先拆 DDD 多模块。按功能聚合查询、规则和持久化实现，跨平台变化集中在真正变化的位置。

```text
campus-progress-monitor/
├─ pom.xml                    Maven 聚合与版本基线
├─ backend/
│  ├─ pom.xml
│  └─ src/main/
│     ├─ java/com/campusprogress/monitor/
│     │  ├─ system/           进程健康；目前唯一业务外 HTTP 实现
│     │  ├─ platform/         [规划] 配置、任务编排、登录状态
│     │  ├─ collection/       [规划] BrowserWorker 与平台 Adapter
│     │  ├─ application/      [规划] 监控资格、差异、历史和查询
│     │  ├─ notification/     [规划] 事件、未读与桌面派发
│     │  └─ persistence/      [规划] 数据源、事务、初始化迁移
│     └─ resources/           应用配置；未来数据库迁移
├─ frontend/src/              Vue 入口与初始化说明页
├─ docs/                      需求、设计、契约及调研
├─ scripts/build.sh
└─ data/                      [运行时创建，忽略] 数据库、浏览器配置
```

`[规划]` 目录不提前创建空类。页面打包为 `frontend/dist`，Maven 将其复制进 JAR 的 static 目录。开发阶段 Vite 本地代理；打包后只启动 Java。

## 模块 Interface 的取舍

调用方只需要知道“检查某个平台”及其结果，不应知道选择器、签名字段或页面路由。PlatformAdapter 将分页、登录判断、响应或 DOM 读取封装在小 Interface 后面。不同平台是真实的变化点，值得保留 Adapter；不为每个普通类再包一层只有一个实现的 Interface。

监控资格与差异规则只操作规范化结果，不依赖 Playwright，可直接用真实场景数据验证。页面只消费公共投递信息，不包含阿里、小红书等专用解析逻辑。扩展性是“增加或复用 Adapter”，不是输入任意网址就自动识别一切。

## 本机访问与数据边界

服务默认绑定 127.0.0.1，运行数据默认项目根目录的 data，启动时解析为绝对路径。后续可通过显式配置更换位置。第一版默认每个平台一个本人账号；不设计远程账号体系。

浏览器配置按平台隔离；Cookie 和令牌不进入 HTTP 返回、代码、日志或业务备份。普通日志只记录平台、任务标识、耗时和脱敏错误码。默认不存页面截图或原始响应；确需排查时显式开启诊断，限制本机权限并定期清理。

后续有副作用的 HTTP 命令应验证 Host/Origin、JSON Content-Type 和同源请求标记，拒绝跨域写入；开发代理仅允许固定的本机来源。不能只依赖“没有 CORS 响应头”防止其他网页触发登录或检查。平台入口和详情链接限制 HTTPS 与已配置的平台域名，不能接受任意 URL 让浏览器访问。以上属于后续业务阶段的实现要求，当前只有无副作用的健康 GET。
