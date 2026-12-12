# 乙：Java 盘点与第一批实现

负责人：Anran-code。工作关联：[PW-01 乙盘点](https://github.com/MilkyChocolate/PlugWorldIM/issues/2)、[Java 角色装配](https://github.com/MilkyChocolate/PlugWorldIM/issues/3)、[MyBatis 与事务配置](https://github.com/MilkyChocolate/PlugWorldIM/issues/4)。本批采用作者自查，未记为独立评审。

## 实现范围

已建立 `backend/java` 标准 Maven 工程、Java 21 构建目标、双角色入口、配置校验、角色内 Mapper/XML 扫描及 Core 事务装配。用户资料和 Gateway 会话查询具有实际 XML；业务数据库操作尚待 PostgreSQL 环境验证。

| 工作项 | 当前结论 | 下一步 / 责任人 |
| --- | --- | --- |
| 构建与角色入口 | 限定 core/gateway；包名和 Maven 坐标统一；配置必须显式提供；JAR 双角色启动已验证 | 乙：接入后续业务服务 |
| 配置 | 密码与签名材料单独存放；校验端口、令牌时长和地址；错误响应不回显敏感值 | 乙、丙：对齐实际运行配置 |
| MyBatis | 按角色扫描，显式结果映射，参数绑定，UUID TypeHandler | 乙：真实 PostgreSQL 类型往返测试 |
| 事务 | Core 的 SqlSessionFactory 与事务管理器使用同一 DataSource | 乙：成功提交、故障回滚及并发测试 |
| Gateway | 只装配会话读取 Mapper；基础 HTTP 健康检查可用 | 乙：WSS 绑定、路由、心跳和撤销处理；丙：只读账号 |
| CoreAuth | 注册、登录、查询、刷新、退出尚未接入 | 乙：PW-03-D/E |
| 好友与群 | 保留丙的独立接口与 XML 范围 | 丙提供业务服务后由乙接线 |
| 消息、同步与 Outbox | 保留丁的独立接口与 XML 范围 | 丁提供最小撤销写入接口和后台任务后由乙接线 |

## 接口衔接清单

拟保持 HTTP 登录协议版本 `1`、WSS 信封版本 `1.0`。Windows 使用 `DESKTOP`；其他客户端和业务插件不在本次产品范围。以下为下一轮与各负责人对齐的项目，不代表已完成业务验收。

- 甲：注册、登录、本人资料、精确用户名搜索；刷新凭据由桌面安全存储；会话替换后的提示及重连。
- 丙：`users`、`sessions`、`user_sync_events` 的字段、唯一性和迁移；Gateway 的只读账号；隔离测试库。
- 丁：会话撤销记录与 Outbox 在同一业务事务中的最小写入接口；撤销事件格式、重试和生命周期。此接口可以先于整项消息功能交付，避免任务互相等待。

Mapper 拆分计划：`UserMapper` 承担用户建立及查询；`SessionMapper` 承担会话锁、替换、刷新轮换和退出；`GatewaySessionMapper` 只读会话槽与撤销原因。当前仅实现上述读取查询，尚未加入 `SessionMapper` 写入。

## 环境与验证

本机已准备 JDK 21、Maven 3.9.15；原默认 Java 为 25，因此验证时显式选择 JDK 21。Docker 当前不可用。

| 检查 | 状态 | 结果 |
| --- | --- | --- |
| 初始化检查 | PASS | 17 个必要文件、任务与验收编号、链接检查通过 |
| 初始化隔离测试 | PASS | 15 项断言通过 |
| Java 单元与角色装配测试 | PASS | JDK 21.0.13.1、Maven 3.9.15；28 项，失败 0、错误 0、跳过 0；clean verify 退出 0 |
| 干净副本独立构建 | PASS | 仅导出 Git 暂存文件，重新 clean verify；28 项全部通过，退出 0 |
| JAR 内 XML 与 Java 字节码 | PASS | 2 个 Mapper XML、12 个应用类，全部 class major 65（Java 21） |
| 可执行 JAR 双角色启动 | PASS | core/gateway 分别启动 HTTP；数据库不可用时均返回 503/DOWN |
| 缺失 XML 失败检查 | PASS | 隔离副本移除 Mapper XML 后启动 core，明确报错并退出 1 |
| PostgreSQL SQL、类型、权限和事务 | BLOCKED | 等待 PW-02 隔离测试环境 |
| NATS、HTTPS/WSS 及业务联调 | BLOCKED | 等待业务模块、PW-02 和契约对齐 |
| Docker 镜像运行 | BLOCKED | 本机未提供 Docker |

Java 验证入口：`mvn -B -f backend/java/pom.xml clean verify`。测试报告在 `backend/java/target/surefire-reports/`。JAR 路径为 `backend/java/target/plugworldim-server-0.1.0-SNAPSHOT.jar`；打包检查读取 ZIP 中的 XML 与 class 版本，并使用临时测试配置分别启动两个角色。缺失 XML 只修改隔离的 JAR 副本，正式产物保持完整。

## 交付与回退

本批不修改数据库，不变更客户端或其他成员的业务文件。移除本批 Java 工程及工作记录即可回退；正式合入后使用新的回退提交保留历史。PW-03 及其子任务必须满足各自的完整验收条件后才能关闭，不把本批装配结果计作全部完成。
