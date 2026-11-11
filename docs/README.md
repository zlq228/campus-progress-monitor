> 实现进度：公共前后端、持久化、调度和小红书、阿里、快手、华为四个平台 Adapter 已实现，并完成已授权账号的读取验证。当前行为见 [平台接入说明](platform-integration.md)和[实现验证记录](implementation-verification.md)；下文的示意接口保留设计依据，以实际源码为准。

# 设计文档索引

本项目已进入代码实现阶段；当前实现与真实账号验证进展以 implementation-verification.md 为准。已确认需求以 requirements.md 为准，前期对话记录保留在 research-and-discussion.md。设计文件中的示意类型用于说明职责，具体签名以源码为准。四个平台的实现范围和局限见 [平台接入说明](platform-integration.md)，公开仓库的保护措施见 [隐私与 GitHub 使用](privacy-and-github.md)。

| 阅读顺序 | 文档 | 回答的问题 |
| --- | --- | --- |
| 1 | [需求](requirements.md) | 查哪些投递、什么时候提醒、什么时候停止 |
| 2 | [整体架构](architecture.md) | 为什么独立本机运行，技术如何配合 |
| 3 | [后端设计](backend-design.md) | 采集、登录、调度、比较与提醒如何工作 |
| 4 | [数据模型](data-model.md) | 保存什么，如何保证状态和通知不丢失 |
| 5 | [接口设计](api-design.md)与 [OpenAPI](api/openapi.yaml) | 页面和后端如何交互 |
| 6 | [前端设计](frontend-design.md) | 看板、历史、详情和登录恢复如何呈现 |
| 7 | [实施与验证](implementation-plan.md) | 分哪些步骤做，怎样证明有效 |
| 8 | [术语表](../GLOSSARY.md)、[ADR](adr/0001-local-standalone.md) | 共同语言与关键取舍 |

## 已收敛的决策树

```text
个人自用
└─ 本机独立程序，每平台约 1 小时检查，休眠暂停
   ├─ Java 后端；专用浏览器人工登录
   │  ├─ Spring Boot + Playwright Java（设计选择）
   │  └─ SQLite + Spring JDBC（设计选择）
   ├─ Vue 3 + TypeScript 页面；macOS 桌面通知
   ├─ 小红书先验证，再接阿里、快手、华为
   └─ 已提交申请的官网当前进度
      ├─ 等待筛选／等待结果：监控
      ├─ Offer：继续监控
      ├─ 已监控后未通过／明确撤回／明确取消：通知、停止、留历史
      └─ 首次发现已失败／尚未提交：不导入监控
```

需求分支已经由用户回答。Spring Boot、SQLite 等内部方案是这次提交评审的设计选择，不冒充用户逐项指定。无需再为已确认的范围重复提问；四家官网实际接口、分页和状态文案属于接入验证要查的事实，不能让用户猜测，也不能在此编造。

## 资料与版本核对

本机检查结果：Java 17.0.16、Maven 3.9.11、Node 22.20.0、npm 10.9.3。Spring Boot 3.5.16 已在 Maven Central 发布，前端依赖版本在 npm 官方 registry 可读取。没有安装或替换系统 JDK、Maven、Node，也没有读取其他项目的业务文件。

- [Spring Boot 3.5.16 POM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-parent/3.5.16/spring-boot-starter-parent-3.5.16.pom)
- [Playwright Java](https://github.com/microsoft/playwright-java#readme)与 [线程约束](https://playwright.dev/java/docs/multithreading)
- [Playwright 登录状态](https://playwright.dev/java/docs/auth)
- [SQLite WAL](https://sqlite.org/wal.html)与 [外键约束](https://sqlite.org/foreignkeys.html)
- [Vue 官方指南](https://vuejs.org/guide/introduction.html)

现已引入 Spring JDBC、sqlite-jdbc 3.53.4.0 与 Playwright Java 1.64.0。启动时创建 SQLite，浏览器按需启动，不自动下载全部浏览器。
