# 平台接入说明

小红书、阿里、快手、华为均已实现独立 Adapter，并用已授权账号完成专用浏览器登录和真实读取。程序只读取投递和流程信息，首次同步建立基线；官网出现后续变化时由公共规则生成事件、更新看板并尝试桌面通知。真实岗位、申请标识和联调明细保存在本机被忽略的 data 目录。

## 读取来源与范围

| 平台 | 页面与稳定标识 | 读取范围 |
| --- | --- | --- |
| 小红书 | `job.xiaohongshu.com/campus/record`；`interviewId` | 页面正常加载的投递列表和步骤；只监控 `statusGroup=doing` 的一个志愿 |
| 阿里 | `campus-talent.alibaba.com/personal/applications`；`id` | 当前与结束两组申请、分页、流程节点及 Offer 子流程状态 |
| 快手 | `campus.kuaishou.cn/recruit/campus/e/#/campus/my-apply`；`applyCode` | 投递列表、分页、当前阶段、归档状态及响应中提供的面试安排 |
| 华为 | `career.huawei.com/cn/personal-center?pageType=myApplication&recType=CR`；`applicationProfileId` | 校招的当前与结束申请列表，再按申请标识关联流程步骤 |

这些是官网页面使用的内部读取响应，不是稳定开放 API。Adapter 在页面加载时监听明确的域名与端点；只有已经观察到的、在读取白名单内的请求才可用于补齐分页或详情。POST 在这里用于官网查询，不发送申请、撤回、修改志愿、确认 Offer 或签约等操作。Cookie、CSRF 字段和授权头只在当前浏览器会话内使用，不写进源码、采集结果或检查日志。

## 各平台规则

小红书沿用 `statusGroup` 区分当前志愿与未开始志愿。`todo` 即使已有投递时间也不加入监控，`finished` 可用于核实既有申请的最终变化；如果同时出现多个 `doing`，返回范围异常，保留原有进度，不随意选第一条。

阿里监听 `/application/applies`，区分 `isEnd=N` 和 `isEnd=Y`。两组都校验页码、响应总数是否在分页期间变化、重复 ID 和必填字段，结束组严格核对累计数量。当前组实测存在 `totalCount` 大于实际返回条数的情况，因此按官网当前列表的读取方式，以不足请求页大小的一页作为结束；这仍依赖官网响应，不能保证官网漏掉的记录可被发现。缺失记录不会据此被判为失败。官网英文流程名 `POST/EVALUATION/INTERVIEW/OFFER/ENTERING/ENTERED` 在 Adapter 内映射为筛选、面试或 Offer 后阶段，原始状态仍保留；仅修正本机阶段分类不发送官网进度变化通知。流程 `DRAFT` 不代表已到达该节点，`FAILED` 才可明确判为未通过；Offer 及协议的发送、确认等子状态参与变化比较，不保存签名下载链接或协议正文。

快手监听 `/recruit/campus/e/api/v1/apply/record/list`，按 `pageNum` 补齐列表并校验总数、重复 ID。若官网请求按 `ifArchive` 筛选，则分别读取两组。`ifArchive=true` 仅表示流程结束，不能自动当作面试失败；只有明确的失败文案才归为未通过。面试标签、时间和状态保留在快照中，内部面试官 ID 和签约链接不保存。可解析的面试时间按官网本地时间转换为东八区时间，原始时间仍保留在节点中。

华为监听 `/api/apig/channelhw/process/getApplicationProfileProcess` 的两组校招列表（按请求参数确认两组齐全，不将同组重复请求当作完整列表），以及 `/api/apig/channelhw/process/getProcessStatusForCR` 的流程详情。详情必须按请求中的申请标识匹配，不能按响应先后顺序对齐。官网未自动展开的历史申请复用已观察到的读取请求补查。步骤状态 `0/1/2/3` 分别映射未通过、完成、进行中、未开始，未知枚举报解析异常；撤销标记与明确结束组可结束既有监控，处于进行中列表的 Offer 继续监控。当前列表响应为数组；官网SUCCESS且data明确为null时按其页面行为视为空组，缺失data或其他结构仍报错。没有自行假设不存在的分页参数。

## 公共规则与失败处理

首次发现已结束的申请只用于核对，不导入主表或历史；已纳入监控的申请明确未通过、撤回、取消或结束时，生成一次最终事件，停止监控并保留历史。Offer 本身不触发停止。为了核实原有申请的结局，每次仍需读取官网历史分组，但停止记录不再产生后续进度更新。

四个平台复用同一套基线、快照比较、通知待办、调度和登录管理逻辑。登录验证的成功观察直接完成该次检查，不紧接着重复采集。已处于相同记录页时使用刷新，避免SPA同地址跳转不发起数据请求而超时。每个平台约一小时检查一次，手动检查有一分钟冷却；电脑休眠暂停，恢复后补查当前状态，不重放错过的每一小时。

登录页、验证码、请求失败、分页不完整、字段结构变化或缺少详情都保留上次有效进度。新增三家 Adapter 在完整读取失败时放弃本次整体更新；不会把不完整数据写成成功，也不会把列表里消失的申请判为拒绝。登录失效需要在专用窗口手动恢复，保存浏览器配置不能延长官网的登录期限。快手SESSION等session Cookie在Context关闭时会丢失，现保存在各平台私有目录并按原有session有效期恢复，不修改持久Cookie过期时间；服务端不再认可时仍需人工重新登录。

临时网络、超时、服务故障和浏览器异常由公共层在同一检查任务内自动恢复，最多重试两次，每次重建Context；限流遵守官网Retry-After。全部失败后才提示读取异常，已有结果保留。401或明确登录跳转才要求重新登录；403表示官网拒绝读取、需要人工查看，后台检查暂停，不能直接认定会话过期。字段结构变化不靠盲目重试恢复，需要维护对应Adapter。运行不调用AI，也不依赖日常Chrome中的ChatGPT扩展。

## 扩展与验证

新增平台时实现 `PlatformAdapter` 并注册为 Spring 组件，提供稳定平台键、固定记录页、独立 Parser 和完整性检查。公共规则不按公司复制；`Database` 根据实际注册的 Adapter 更新可用状态。新增平台还需补充平台目录、前端显示名称及隔离样本，不能仅注册一个空实现就宣称接入成功。

`PortalParserTest` 验证三家的状态和敏感字段筛选；`PortalBrowserTest` 使用完全虚构的网络路由验证阿里 POST 分页、快手 GET 分页和华为按 ID 关联详情。与既有测试一起执行：

```bash
npm --prefix frontend run build
mvn -pl backend -am verify -Dmonitor.browser-tests=true
python3 scripts/test_privacy_check.py
python3 scripts/privacy-check.py
```

隔离测试不操作真实申请。真实联调只验证当前账号、当前网页版本下的读取，不能覆盖所有未来节点、风控情形或长期登录期限；官网改版后需要按真实读取证据更新 Adapter。
