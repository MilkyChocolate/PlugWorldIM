# 丙：好友事务核心与 HTTP 的 AI4SE 记录

## 2026-12-14：同步主分支与接口确认

负责人要求先检查成员评论及最新 main，解除已经到位的前置，再解决冲突或 rebase 后继续。主代理核对乙 PR #38、甲 PR #43 及各关联 Issue：默认 Core 的真实 Outbox writer 已合入；甲已在 [#23 的回复](https://github.com/MilkyChocolate/PlugWorldIM/issues/23#issuecomment-7688725010)确认好友 HTTP 字段及首次 DIRECT 的双事件策略，成员事件 userId 的最终同步投影仍待丁确认。

主代理保留原分支快照，将个人分支无冲突 rebase 到 main `653408862eb3fa329467a0bfeafb7584c0fdefc7`。range-diff 显示原三笔提交内容保持一致；新核心提交为 `8bbada8`，同步候选为 `fefbf96de5f91e047d25e971f49847c1f43697ca`。该候选实际执行 `mvn -B -ntp -f backend/java/pom.xml clean verify`：90 项通过（含 Social 的 24 项），失败、错误、跳过均 0，退出 0，构建成功。新增的一项来自 main 的 Core Outbox 装配验证，不将历史 89 项与本轮相加。隔离 PostgreSQL 集群已关闭。

据此更新 #19、#22–#26、父任务 #17/#18 的正文和原始验收清单：解除 #38 导入及甲好友字段确认的旧阻塞；#22 仍缺容器探针与生产 NATS 链路，#24/#25 仍缺各自实际前置及丁最终成员投影。GPT 的技术判断是现在可以继续本模块 HTTP，不必等待整个部署任务关闭；负责人本轮要求是同步并继续工作，没有虚构其逐项批准设计。

后续执行代理 `/root/issue23_http` 在 #23 认领四份新增文件及验证脚本，主代理继续管理 Git 与验收。派发要求摘要：按甲已确认的模型实现好友 GET/PUT；两个 ID 同值，写回执包含规范用户对与两名成员；以真实 MyBatis、AuthService、正式迁移和受限 Core LOGIN 启动独立 HTTP 测试。公共 Core/Gateway 入口仍由乙维护，不以显式测试装配声称生产接线完成。HTTP 实际结果在完成复验后补录。

## HTTP 实现与代理自测

执行代理新增 SocialHttp、独立 PostgreSQL 夹具、HTTP 测试与 friends.openapi.json，并将 verify-social.ps1 改为逐一检查两个本轮报告。GET 返回公开资料与同值的 friendshipId/directConversationId；PUT 只接受 Bearer 与完整目标 UUID，拒绝 body/query，新建关系返回 201，重放返回 200。现有 Social、Mapper/XML、DDL、角色与公共入口均未修改。

主代理提前读审控制器、契约、夹具和测试，接受独立的显式 Web 测试装配；要求初始化断言失败也关闭集群、HTTP 请求设置超时，并检查实际响应与本地契约形状。代理已补 Exception/Error 清理、20 秒请求超时及 HTTP client/context 关闭断言。这些为 AI 审查判断，不记录成负责人的逐项批准。

首次普通沙箱 Maven 调用因依赖解析权限失败，实际运行测试为 0；在具备权限的执行环境使用缓存后，HTTP 首轮 27 项通过，无测试失败。最终代理执行上述 verify-social.ps1：核心 24 项（43.02 秒）、HTTP 27 项（41.07 秒），共 51 项，失败、错误、跳过均 0，退出 0。HTTP 覆盖双向读取与 8 路并发、实际身份失效、格式与越权输入拒绝、409、事件失败全回滚以及查询失败 500；不以空列表掩盖存储故障。集群关闭后 postgres/pg_ctl 无残留。

主代理静态检查、暂存范围和公开边界扫描通过；初始化检查退出 0，共 133 个路径。在实现候选 `ce393dd082cd0ebbfd4d1bb61de1f5a9929ef908` 上，主代理独立复跑 verify-social.ps1：核心 24 项（40.62 秒）、HTTP 27 项（42.00 秒），合计 51 项全部通过，退出 0。随后执行 `mvn -B -ntp -f backend/java/pom.xml clean verify`：同一候选实际全套 117 项通过（包含专项 51 项），失败、错误、跳过均 0，JAR 构建成功，退出 0。117 是本轮全部 Surefire 报告的实测总数，不是跨版本求和。测试结束后 postgres/pg_ctl 无残留，SocialHttp.class major=65；实际运行时仍为 Java25，Java21运行时未单独验证。最终仅补本段及个人索引，不改变已复验产品文件。

HTTP 与事务阶段已具备交审证据，原始好友列表验收项据实勾选；#23 整单仍 open、PR #42 保留 Draft。默认生产注册、Gateway、HTTPS/WSS、NATS 和实际同步消费仍未验证，公共入口由乙接线，完整会话/双成员快照在 #25/#26 交付。

## 历史：原核心阶段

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
