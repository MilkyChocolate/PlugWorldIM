# 丙：好友事务核心的 AI4SE 记录

日期：2026-12-14。任务：[PW-05-A #23](https://github.com/MilkyChocolate/PlugWorldIM/issues/23)。本阶段基准为本项目 main `5c54d61657af5882f6bd46f63cc7e241ff5c7c72`，实际核心实现提交为 [6ade2d2ee6719f97388e11abe4cf6c45bf1a2176](https://github.com/MilkyChocolate/PlugWorldIM/commit/6ade2d2ee6719f97388e11abe4cf6c45bf1a2176)。负责人为丙（MilkyChocolate），执行代理为 `/root/issue23_social_core`；主代理负责 Git、公开记录与实际复验。这属于 GPT 辅助作者自查，不是另一成员的独立批准。

## 需求与范围

负责人要求整理 AI4SE 后开始 #23。主代理先核对现有鉴权、正式数据库迁移、角色权限及用户事件约定，再派发可独立验证的事务核心。实际派发内容摘要：

> 只实现 Social、FriendMapper/XML、真实 PostgreSQL 专属测试与验证入口。身份来自 AuthService，不接受调用者传入 actor；同一事务建立唯一 DIRECT、好友和两个有效成员。用户按 PostgreSQL UUID 顺序锁定，重放不增加关系或事件。好友、成员或任一接收者事件插入失败时全回滚。尚未确认的 HTTP 与成员事件不能自行实现。

执行代理按 Issue 认领的六个文件实施，主代理另补本人的 AI4SE 索引导航，最终范围为七文件；不接线公共入口或修改正式 DDL、角色、构建依赖。HTTP 响应表示和默认生产装配仍未实现，不能把事务核心的测试通过记作 #23 整单完成。

## 分析与设计取舍

AI 提出并实现了以下方案，由主代理检查生产三份文件及实际测试：

- 以现有 `TransactionTemplate` 和同一 DataSource 的生产 MyBatis XML 执行。生产代码中没有 JdbcTemplate 或独立 JDBC 业务 SQL。
- 初次鉴权取得身份后，先锁 users，再次鉴权，以拒绝锁等待期间已失效的身份；好友列表也在事务内锁当前用户后再次鉴权。
- 直接使用数据库 `ORDER BY user_id` 的规范顺序。Java `UUID.compareTo` 的有符号顺序与 PostgreSQL 不同，测试用跨 `7fff` / `8000` 的 UUID 验证。
- 严格检查现有 DIRECT 的两名有效成员、规范用户对和角色；成员缺失、离开、额外成员或错误角色均拒绝，不静默修复。合法已存在 DIRECT 可纳入好友关系。
- 本阶段只为双方各写 `friend.changed` 和 `conversation.changed` 两条事件，subject 为直接会话 ID，revision 来自对应持久行。完整 JSON 一次 INSERT，独立 eventId，不把 cursor 当 revision 或写入 payload。
- 不写当前约束不支持的好友 Outbox，不生成额外 friendshipId，不把尚未确认的成员事件当作已交付。内部结果只提供直接会话 ID、规范用户对和是否新建。
- 所有数据库异常继续传播；不把故障转为空列表、成功重放或业务冲突。

## 实现与主代理复核反馈

执行代理先落盘 Social、FriendMapper 和 XML，供主代理提前审查，再补测试。主代理确认用户排序、完整 payload、成员检查及不写好友 Outbox，并要求新增两类实测：调用方捕获嵌套失败时仍 rollback-only；不同好友操作共享同一用户时，必须在真实 PostgreSQL 用户锁后分配事件。

测试准备时，执行代理自查发现角色前缀需要满足正式脚本的 `pwim_` 规则，在首轮编译前统一为 `pwim_social`；没有放宽正式脚本验证。工具通过官方 Maven 发行包及 SHA512 校验准备，不增加 Maven 依赖或修改公共构建配置。

## 验证与调试

验证入口：

```powershell
powershell -NoProfile -File scripts/verify-social.ps1 -Maven $env:PWIM_MAVEN -Psql $env:PWIM_SOCIAL_PSQL
```

依赖 Java 21 或以上、Maven、Python 3.10 或以上及 PostgreSQL 16 的 psql；也可使用 `pwsh` 运行脚本。工具路径为本机显式参数，不写入产品配置。缺少工具、零测试、跳过或测试失败均非零退出，并读取本次 Surefire XML，不能复用过期报告。

测试使用已声明的 EmbeddedPostgres 16.16，在随机端口启动独立临时集群，通过本项目正式 `provision_roles.py bootstrap`、`migrate.py` 和 `provision_roles.py grant` 完成两版迁移与授权。生产 Mapper 通过真实 `pwim_social_core` LOGIN 的独立 DataSource 连接；检查 current_user、迁移所有权与拒绝 DDL。管理员连接仅用于隔离夹具、故障注入和结果核验。

EmbeddedPostgres 的默认本地 trust 不证明密码握手，不能把真实角色连接的权限证明称为 SCRAM 验证；此套不替代部署验收。

首轮：22 项 PASS，failures/errors/skipped 均 0，测试耗时 33.42 秒，脚本退出码 0。该轮没有实际测试失败；角色前缀问题在执行前修正。主审要求的用户锁等待与身份再验证两项加入后，完整复跑 24 项 PASS，failures/errors/skipped 均 0，测试耗时 30.48 秒，脚本退出码 0。运行环境为 Windows、Java 25.0.5、Maven 3.9.9 与 PostgreSQL 16.16。

覆盖空列表、双方和第三人隔离、确定排序、8 个双向并发请求与重复重放、四类成员损坏、身份失效、正式权限、合法 DIRECT 复用与事件 revision、五类中途插入失败后全回滚，以及外层捕获异常后的 rollback-only。故障均只注入独立临时集群，结束后关闭该集群，不操作已有数据库实例。

## 交付与限制

主代理实际复跑上述专属入口，24 项通过，失败、错误和跳过均为 0，退出码 0；随后以同一产品文件运行 `mvn -B -f backend/java/pom.xml verify`，本次全套 Java 共 89 项通过，失败、错误和跳过均为 0，构建成功、退出码 0。89 是这一候选的实际全套结果，不是将其他版本的测试数量相加。`Social.class` major version 为 65，证明 Java 21 字节码；实际测试运行于 Java 25.0.5，Java 21 运行时尚未单独验证。隔离 PostgreSQL 进程均已关闭。

本记录随核心实现的同一阶段 PR 提交；最终 CI 和远端 PR 链接在 #23 回填，未合并前不记 main 复测。本阶段仍保持 Draft，不自动关闭整个 #23。

HTTP 控制器、默认生产装配、Gateway 路由、HTTPS/WSS、生产 NATS 与成员事件消费均为 NOT_RUN。本阶段只证明好友核心事务与生产 SQL 的数据库行为；成员事件契约仍需明确，客户端回放和整条同步链路不在这次证明范围内。回退为撤回本阶段六文件变更，不新增或回退数据库迁移。
