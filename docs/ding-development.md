# 丁：按依赖推进的开发与提交顺序

本清单对应 [实际盘点](ding-inventory.md)，由丁执行、甲评审。每阶段验证后单独提交；测试失败先修复，不把尚未运行的验证记为通过。

## 当前交接（2026-12-15）

下方“本轮交接”和各组件检查是 2026-12-12 至 13 日的历史快照，不代表当前阻塞。PW-06 消息事务与 WSS 已经 [#61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61) 合入，PW-07 同步查询和定稿契约已经 [#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) 合入 main `8d70c3a`。丁的当前工作是逐项核对 [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)、[#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13)、[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14)、[#15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15) 的最终证据和 main 复核；协议及安装版证据见 [同步约定](sync.md)、[WSS 约定](wss.md)和[集成验证清单](ding-integration-cases.md)。#11 的盘点及许可声明也须按真实制品复核。缺失验证继续写 NOT_RUN，不能把其他成员的测试计为丁独立测试。

| 顺序 | 任务与提交边界 | 开始条件 | 最低验证 |
| --- | --- | --- | --- |
| 1 | PW-01：盘点与接口确认 | 已明确模块职责 | 字段、协议、事务边界与负责人确认 |
| 2 | PW-06：消息 Mapper/XML 与发送服务 | PW-02/PW-03 到位；统一数据源、会话检查及成员表契约明确 | 正常发送；同请求重试返回同消息和序号；不同内容或发送者冲突；非成员拒绝；回滚不留消息、序号更新或事件 |
| 3 | PW-06：Outbox Mapper/XML 与发布服务 | 消息事务和 NATS 配置可用 | 发布成功才标记；超时回滚；重启重试；重复可去重；并行 worker 不重复锁取；session.revoked 兼容 |
| 4 | PW-06：WSS 文档及乙负责的入口接线 | 消息与 Outbox 本地测试通过 | 回滚无成功 ACK；提交后 ACK；message.created 投递；错误码与客户端协议一致 |
| 5 | PW-07：SyncInput 与请求校验 | 已确认同步请求契约及共享异常接口 | 非法 JSON、尾随数据、超长数字、指数、小数、负数、输入边界、limit 上限 |
| 6 | PW-07：用户及会话增量同步 Mapper/XML 与服务 | PW-05/PW-06 到位；用户事件、成员关系和密钥接口明确 | 游标防篡改及跨用户拒绝；空页；连续分页；序号缺口失败；退出成员拒绝；读取失败不推进客户端进度 |
| 7 | PW-08：服务端幂等与客户端联合验证 | PW-04/PW-05/PW-06 到位，甲配合 | 提交后丢 ACK 再重试；只生成一条消息和一个持久事件；返回首次结果；重连同步补齐 |

## 实现约定

Java 根包采用项目约定的 `io.github.milkychocolate.plugworldim`，实际目录布局与乙的 Java 装配保持一致。丁只编写 Messages、Sync、SyncInput、SessionOutbox、对应 Mapper/XML、测试和 WSS 文档。pom.xml、Config、CoreAuth、Gateway 及数据库迁移由其负责人维护。

产品应能独立构建和运行。消息、序号和 Outbox 插入共用事务；服务成功结果必须在事务提交后才由入口发送。发布成功但数据库提交失败会导致重投，必须明确至少一次投递语义。

## 早期交接快照

- 分支：`feat/ding-messages-sync`，基于本地 main 的 `0ddf8d4` 创建；未推送，未声称已与最新远端同步。
- 已完成消息、Outbox 与同步职责清单，见 [实际盘点](ding-inventory.md)。
- 初始化验证：`powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1` 通过（退出码 0）；`git diff --check` 通过。
- 完整产品验证：NOT_RUN；已加入与外部模块无关的 SyncInput，尚未接入 HTTP 服务。
- 当前阻塞：乙和丙的基础模块未到位。下一步为对齐乙、丙接口，再执行上表第 2 项。
- 独立评审、远端 CI 和联合验收：NOT_RUN；此记录不关闭任何团队总任务。

## 独立输入组件检查

依赖阻塞期间，先完成第 5 项中的纯 JDK 数值规范化部分，不代表提前完成 PW-07。文件位于标准 Maven 源码目录；未创建或修改乙负责的 pom.xml。

运行 `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-sync-input.ps1`。已在 JDK 25 上以 `javac --release 21` 编译，21 项检查通过，退出码 0；Java 21 实际运行环境验证 NOT_RUN。

覆盖整数与指数、数值上界、非整数和负数、字符串原样保留、UTF-8、空白压缩、非法数值、缓冲区上界及 I/O 错误传播。它不是完整 JSON 验证器：后续 Sync 必须使用 JSON 解析器拒绝非法结构及尾随内容，并验证字段。

为独立于尚未提供的共享异常类型，组件以专用 `SyncInput.InvalidSyncInput` 表示输入校验失败；乙的 HTTP 接线须仅将该类型映射到 400 / VALIDATION_FAILED。I/O 失败和未知异常不能伪装成正常结果。组件只限制规范化后的缓冲区，不限制总输入字节数；服务入口须明确请求体限制。

回退本次组件提交即可移除独立组件、测试与脚本；无数据库或部署变更。消息事务、Outbox 发布和同步路由尚未实现。

## PW-06 请求校验阶段

已增加 `Messages.validate` 与不可变请求结果，以及 [WSS 接线约定](wss.md)。覆盖字段完整性、拒绝额外字段、UUID、消息类型和版本、文本类型、空文本及 Unicode 码点边界。不创建消息、不发 ACK、不改变鉴权或数据库。

`powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1`：SyncInput 21 项、Messages 29 项通过，退出码 0；以 JDK 25 的 `--release 21` 编译。数据库与网络验收 NOT_RUN，PW-06 保持未完成。入口仍需由乙提供 JSON 解码、认证及事务接线，丙提供数据表。

## PW-07 用户游标阶段

新增 `SyncCursor`：以 HMAC-SHA256 绑定用户 UUID 和正整数进度，使用项目专用的 `plugworldim-sync-user-cursor-v1` 签名域。游标为无填充的 Base64url，初始值为字符串 `0`。客户端须原样保存游标，不自行构造或解释。构造时复制密钥，调用者后续修改数组不影响签名。

`InvalidCursor` 对应 400 / VALIDATION_FAILED；密码学设施失败正常抛出内部错误。解码验证签名、用户、长度和规范编码，但不能证明游标对应的事件仍存在；同步服务仍需核对数据库事件、用户会话与授权。生产密钥由乙的配置提供，不在源码中写入真实密钥。尚未接入 HTTP 路由，PW-07 未完成。

测试包含独立计算的固定向量、位置边界、跨用户、错误密钥、逐字节篡改和非规范 Base64 编码；运行入口与上述组件测试相同。

实际结果：SyncInput 21 项、Messages 29 项、SyncCursor 59 项，合计 109 项通过，退出码 0。初始化检查与 `git diff --check` 通过。当前使用 JDK 25 / `--release 21`，Java 21 运行环境、数据库、NATS 和端到端验证仍为 NOT_RUN。

下一阶段先提供 [会话撤销 Outbox 最小接口](outbox-contract.md)，与乙 #4/#5/#7、丙 PW-02 对齐，不等待整个 PW-03 或 PW-06 完成。真实持久化依赖 Maven/MyBatis、数据源与表结构；接入后先支持会话撤销，再实现消息事务和同步查询。当前只完成可独立测试的组件，不将整项 PW-06/PW-07 标记为完成。

## 早期任务入口快照

| 工作 | Issue | 当前状态 |
| --- | --- | --- |
| PW-01 盘点与 SDK 对接 | [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) | 盘点已有，甲复核与 SDK 对接待完成 |
| PW-06-A 撤销 Outbox 最小接口 | [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12) | 契约、Java 接口与事件模型完成；乙丙确认及持久化/发布待完成 |
| PW-06-B 消息事务与 WSS | [#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13) | 请求校验完成；数据库与网络接线 BLOCKED |
| PW-07 增量同步 | [#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) | 输入与游标组件完成；查询及 HTTP 接线 BLOCKED |
| PW-08 ACK 丢失联调 | [#15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15) | BLOCKED，NOT_RUN |

上述 Issues 已由当前账号 crimelody 创建并认领丁的部分。未更改其他成员任务、未推送本地分支，远端目前只能查看 Issue 中的契约摘要。

本轮首先提交撤销事务契约 `3cadd6b`，随后增加 `SessionOutbox.enqueueRevocation` 接口和不可变事件模型；不提供空实现，不创建伪持久化 Bean。事件模型测试不代表事务或发布测试。表字段/约束、MyBatis 类型映射、事务注入和 Gateway 消费均仍待对应负责人确认；确认前不实施未经验证的 SQL 或关闭 #12。

验证：`scripts/test-ding-components.ps1` 通过 SyncInput 21、Messages 29、SyncCursor 59、SessionOutbox 19 项，合计 128 项，退出码 0；初始化检查与差异空白检查通过。数据库事务/NATS/HTTP/WSS 集成均 NOT_RUN。本轮只增加接口与事件模型，回退该提交不涉及数据库或部署回滚。

## 同步输入与 SDK 对接补齐

已核对甲 PR #10 的盘点文档，结果见 [SDK 对接核对](ding-sdk-review.md)，不替代 GitHub 批准或客户端运行验证。新增 [同步接口说明](sync.md) 与 [集成用例](ding-integration-cases.md)。

修复 `SyncInput` 将 `1e2e3` 等非法后缀规范化成合法数字的风险（提交 `834f88a`）；新增 `SyncRequest`，校验解码后的两类请求、字段、UUID、版本、游标长度及精确整数分页参数。大整数先封顶再转换，不经 Double 丢失精度。未知版本映射 426，其余输入错误为 400。

最新组件检查：SyncInput 27、Messages 29、SyncCursor 59、SessionOutbox 19、SyncRequest 40，合计 174 项通过，退出码 0。初始化与差异检查通过。JSON 解析器/HTTP 路由尚未接线，完整非法 JSON、重复键、尾随内容及总输入大小验证仍 NOT_RUN；数据库与网络集成同样 NOT_RUN。

下一步仍为 #12 的乙丙契约确认与真实持久化实现；同步校验组件不承担身份认证、成员授权或数据库查询。新增模块可随对应提交回退，无数据库变更。
