# 秋招进度监控 Campus Progress Monitor

个人本机使用的招聘进度聚合程序。后端采用 Java 17 / Spring Boot，页面采用 Vue 3 / TypeScript，数据保存在 SQLite。已接入小红书、阿里、快手、华为，读取官网投递进度并在变化时提醒。

## 已实现

- 专用浏览器人工登录、会话保存、登录恢复与超时/取消；不接收用户密码和验证码。
- 四个平台独立 Adapter，读取正常页面加载的投递响应；补齐阿里、快手分页及华为流程详情，按官网稳定申请 ID 对齐。
- 每平台约一小时的定时检查、单平台人工检查与首页“检查所有平台”、同平台任务互斥、网络错误有限重试与进程重启恢复。
- SQLite 迁移校验、进程锁、有效观察快照、变化事件、网页未读和独立通知待办。
- 监控中、通知和平台管理；投递表格分列显示公司、岗位、最新状态、状态读取时间和官网链接；每条可展开/收起，向下滚动自动加载更多，支持筛选、已读和移动布局。
- 明确未通过/撤回/取消/结束后提醒并移出列表，不单独展示历史页面；Offer继续监控；首次已结束和未提交记录排除。
- macOS本机通知、派发重试与网页未读保留；系统接受通知不代表用户实际看见。

四个平台已完成专用浏览器登录与真实读取验证。小红书只监控官网正在进行中的一个志愿，排除未开始的其他志愿；其他三家纳入已提交且仍在流程中的申请。首次已结束记录不会导入看板，历史列表仍会读取，以核实已监控申请是否结束。具体范围和限制见 [平台接入说明](docs/platform-integration.md)及[实现验证记录](docs/implementation-verification.md)。数据源不包含邮件、短信或官网响应未提供的信息。

## 启动

首次构建，在项目根目录执行：

```bash
bash scripts/build.sh
bash scripts/install-browser.sh
bash scripts/start.sh
```

macOS的start.sh会让Java在后台独立运行，等待健康接口就绪后才报告启动成功。关闭启动终端或结束对话不会停止服务，重复执行不会启动第二份。它不设置开机或登录自启；注销或重启电脑后需重新执行。打开 http://127.0.0.1:18080/#/platforms ，点击对应平台“连接平台”，在打开的官网窗口完成登录，然后点击“我已登录”。程序核实登录后自动检查一次，之后约每小时运行。网页可关闭；电脑休眠期间暂停，恢复后查询当前状态。

默认使用已安装的Microsoft Edge，人工登录窗口与后台采集使用同一选择。登录配置独立保存，不读取或覆盖日常Edge/Chrome的数据。也可以在启动前选择其他浏览器，修改后需重启程序：

```bash
MONITOR_BROWSER=edge bash scripts/start.sh
# 或 MONITOR_BROWSER=chrome bash scripts/start.sh
# 使用Playwright Chromium时，先下载再启动
MONITOR_BROWSER=chromium bash scripts/install-browser.sh
MONITOR_BROWSER=chromium bash scripts/start.sh
```

各浏览器使用独立的项目配置目录。旧版本Chrome项目登录态会在首次使用Edge/Chromium时，通过Playwright导出Cookie及当前招聘页面来源的localStorage、IndexedDB并导入新目录，保留原目录；这一步需要原Chrome仍已安装。临时迁移文件仅本人可读写，用后删除。官网可能仍要求重新登录，迁移不能延长会话有效期。之后各浏览器的登录独立维护，不持续相互同步。网页中的“前往官网”由系统默认浏览器打开。

停止后台服务用 `bash scripts/stop.sh`，查看本机连接用 `python3 scripts/local-service.py status`。修改浏览器、数据目录或构建版本后先stop再start。日志和进程信息保存在Git忽略的data/runtime目录；程序意外退出后需重新start，不自动重启。开发时仍可用 `bash scripts/run.sh` 前台运行并用Ctrl+C停止；关闭其终端会停止服务。不要同时启动两套程序使用同一数据目录。后台启动当前仅支持macOS，并需要Python 3。

## 开发与验证

Java 17、Maven 3.9+；Node 20.19+ 或 22.12+。

```bash
# 后端（根目录执行；开发时仍建议显式指定数据目录）
mvn -pl backend spring-boot:run -Dspring-boot.run.arguments=--monitor.data-dir=/absolute/path/to/campus-progress-monitor/data

# 另一个终端启动网页
cd frontend
npm ci
npm run dev
```

开发网页 http://127.0.0.1:15173 代理到本机18080端口，打包后不需要Vite服务。

```bash
mvn test
# 本机有Chrome时，包含真实浏览器的隔离fixture测试
mvn test -Dmonitor.browser-tests=true
# macOS后台启动与停止回归（需要先构建JAR；使用隔离数据目录与随机端口）
python3 scripts/test_local_service.py
```

测试使用独立临时数据库，不向真实招聘申请写入，不把演示数据导入个人数据目录。浏览器测试截图保存在 backend/target/browser-checks，仅用于验证。

## 运行配置

| 环境变量 | 默认值 | 作用 |
| --- | --- | --- |
| MONITOR_DATA_DIR | 根目录启动时为data | SQLite、浏览器配置与进程锁；建议绝对路径 |
| MONITOR_NOTIFICATIONS_ENABLED | true | macOS桌面通知；false仍保留网页事件 |
| MONITOR_SCHEDULING_ENABLED | true | 定时检查与运行日志清理 |
| MONITOR_HEADLESS | true | 自动检查无界面；人工登录始终打开可见窗口 |
| MONITOR_BROWSER | edge | 专用浏览器：edge、chrome、chromium；修改后重启，未安装时按所选浏览器报错，不静默切换 |

服务只绑定127.0.0.1；浏览器数据、Cookie、数据库和日志不进入版本管理。页面不把个人记录缓存到localStorage。不要删除data来解决普通登录失效，使用“重新登录”即可。

## 文档

[设计索引](docs/README.md) · [需求](docs/requirements.md) · [后端](docs/backend-design.md) · [数据模型](docs/data-model.md) · [接口与OpenAPI](docs/api-design.md) · [前端](docs/frontend-design.md) · [术语](GLOSSARY.md) · [调研](docs/research-and-discussion.md)。

## GitHub 与隐私

公开仓库：[zlq228/campus-progress-monitor](https://github.com/zlq228/campus-progress-monitor)。本地已初始化 main 分支并配置 origin；尚未暂存、提交或推送，远程仍为空。

运行数据、登录配置、数据库和诊断输出由 .gitignore 排除。首次提交前执行 `python3 scripts/privacy-check.py`；已安装的仓库级 pre-commit 与 pre-push hooks 分别检查暂存内容和待推送历史。检查范围与后续认证方式见 [隐私与 GitHub 使用](docs/privacy-and-github.md)。
