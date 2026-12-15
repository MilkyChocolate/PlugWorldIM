# 丁：按依赖推进的开发与提交顺序

本清单对应[实际盘点](ding-inventory.md)，记录丁的开发计划、阶段验证和最终交接。作者负责实际代码、人工取舍与提交，GPT 辅助自查不构成独立审批。每阶段验证后单独提交，不把尚未运行的验证记为通过。

## 当前交接（2026-12-15）

丁负责的 PW-01、PW-06、PW-07 和 PW-08 已完成本期实现、契约、验证及跨模块交接，#11 至 #15 均已关闭。

| 工作 | Issue | 最终状态 | 主要交付 |
| --- | --- | --- | --- |
| PW-01 盘点与 SDK 对接 | [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) | DONE / CLOSED | #32 基础组件及契约 |
| PW-06-A 会话撤销 Outbox | [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12) | DONE / CLOSED | #37、#51 |
| PW-06-B 消息事务与 WSS | [#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13) | DONE / CLOSED | #61 |
| PW-07 增量同步 | [#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) | DONE / CLOSED | #85 |
| PW-08 ACK 丢失联验 | [#15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15) | DONE / CLOSED | #75、#84、#87、#88 联验 |

### 最终交付与验证

- 会话撤销 Outbox 由 #37、#51 交付，生产生命周期及 Gateway 消费由乙接线；丙 #22 六服务部署验收8/8通过。
- 消息事务与自动发布由 [#61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61) 合入 main `31b2bd6`。
- 增量查询及正式契约由 [#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) 合入 main `8d70c3a`，最终契约提交为 `0991825`。
- #85 最终候选与合并提交文件树一致，Java CI 均为279/279，Bootstrap 通过。
- 丁的阶段测试、远端 CI 和其他成员独立验证分别记录，不重复累计。
- #19 已完成数据库读侧交接，无新增 DDL、迁移或重复事件生产者。
- 丙 [#89](https://github.com/MilkyChocolate/PlugWorldIM/pull/89) 已合入 main `4348f3c`，正式同步 OpenAPI 接入 Swagger，#26 已关闭。
- 甲已在 [#88 正式验收](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518) 记录 main `4348f3c` 的安装版 AT-01 至 AT-06 全部通过及四份 Swagger 文档验证结果。
- 乙的 [#90](https://github.com/MilkyChocolate/PlugWorldIM/pull/90) 已合入 main `9031595`，SyncPostgresTest、core.im.SyncPagesTest 两项必查报告配置已交付。乙侧专项19/19及报告缺失拒绝验证通过，合并后 main Java CI 与 Bootstrap 均通过。

丁本期无剩余核心功能开发任务。后续参与文档收口、课程报告、英文展示、ZIP 复现及必要的联调问题处理。

当前协议及验证细节见[同步约定](sync.md)、[WSS 约定](wss.md)、[Outbox 契约](outbox-contract.md)、[集成验证清单](ding-integration-cases.md)及[丁的 AI4SE 五阶段证据](ai4se/ding/README.md)。

本期不新增失权协议、自动复权、独立成员移除或数据库迁移。未取得独立证据的测试仍保留实际验证限制。

以下开发计划及阶段记录为2026-12-12至13日的历史快照，不代表当前阻塞状态。

## 原始开发顺序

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

Java 根包采用项目约定的 `io.github.milkychocolate.plugworldim`，实际目录布局与乙的 Java 装配保持一致。

丁负责 Messages、Sync、SyncInput、SessionOutbox、对应 Mapper/XML、测试和 WSS 文档。pom.xml、公共 Config、CoreAuth、Gateway 及数据库迁移由其负责人维护；需要跨模块接线时，由相关负责人确认并交付。

产品应能独立构建和运行。消息、序号和 Outbox 插入共用事务；服务成功结果必须在事务提交后才由入口发送。发布成功但数据库提交失败会导致重投，必须明确至少一次投递语义。

## 早期交接快照

- 分支：`feat/ding-messages-sync`，基于当时本地 main `0ddf8d4` 创建。
- 已完成消息、Outbox 与同步职责清单，见[实际盘点](ding-inventory.md)。
- 初始化验证：`powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1` 通过，退出码0；`git diff --check` 通过。
- 当时完整产品验证为 NOT_RUN；已加入独立 SyncInput，尚未接入 HTTP 服务。
- 当时阻塞为乙和丙的基础模块未到位，后续按依赖完成接线。
- 当时独立评审、远端 CI 和联合验收为 NOT_RUN。

## 独立输入组件检查

依赖阻塞期间，先完成原始开发顺序第5项中的纯 JDK 数值规范化部分。文件位于标准 Maven 源码目录，未创建或修改乙负责的 pom.xml。

运行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-sync-input.ps1
```

已在 JDK 25 上以 `javac --release 21` 编译，21项检查通过，退出码0。

覆盖整数与指数、数值上界、非整数和负数、字符串原样保留、UTF-8、空白压缩、非法数值、缓冲区上界及 I/O 错误传播。

SyncInput 不是完整 JSON 验证器。完整 JSON 结构、重复键、尾随内容及总输入大小由服务入口负责。

组件以专用 `SyncInput.InvalidSyncInput` 表示输入校验失败，映射为 400 / VALIDATION_FAILED。I/O 失败和未知异常不能伪装成正常结果。

## PW-06 请求校验阶段

增加 `Messages.validate` 与不可变请求结果，以及[WSS 接线约定](wss.md)。

覆盖字段完整性、拒绝额外字段、UUID、消息类型和版本、文本类型、空文本及 Unicode 码点边界。此阶段不创建消息、不发 ACK、不改变鉴权或数据库。

运行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1
```

SyncInput 21项、Messages 29项通过，退出码0；以 JDK 25 的 `--release 21` 编译。

当时数据库与网络验收为 NOT_RUN，后续由 #13、#61 及乙的公共入口接线完成实际验证。

## PW-07 用户游标阶段

新增 `SyncCursor`：以 HMAC-SHA256 绑定用户 UUID 和正整数进度，使用项目专用的 `plugworldim-sync-user-cursor-v1` 签名域。

游标为无填充的 Base64url，初始值为字符串 `0`。客户端须原样保存游标，不自行构造或解释。构造时复制密钥，调用者后续修改数组不影响签名。

`InvalidCursor` 对应 400 / VALIDATION_FAILED；密码学设施失败正常抛出内部错误。

解码验证签名、用户、长度和规范编码，但不能证明游标对应的事件仍存在；同步服务仍需核对数据库事件、用户会话与授权。生产密钥由乙的配置提供，不在源码中写入真实密钥。

测试包含独立计算的固定向量、位置边界、跨用户、错误密钥、逐字节篡改和非规范 Base64 编码。

实际结果：SyncInput 21项、Messages 29项、SyncCursor 59项，合计109项通过，退出码0。初始化检查与 `git diff --check` 通过。

当时尚未接入 HTTP 路由，真实查询及接线随后由 #85 完成。

## 早期任务入口快照

以下为需求盘点及基础组件阶段的原始状态，仅保留开发过程证据。

| 工作 | Issue | 当时状态 |
| --- | --- | --- |
| PW-01 盘点与 SDK 对接 | #11 | 盘点已有，甲复核与 SDK 对接待完成 |
| PW-06-A 撤销 Outbox 最小接口 | #12 | 契约、Java 接口与事件模型完成；乙丙确认及持久化/发布待完成 |
| PW-06-B 消息事务与 WSS | #13 | 请求校验完成；数据库与网络接线 BLOCKED |
| PW-07 增量同步 | #14 | 输入与游标组件完成；查询及 HTTP 接线 BLOCKED |
| PW-08 ACK 丢失联调 | #15 | BLOCKED，NOT_RUN |

首先提交撤销事务契约 `3cadd6b`，随后增加 `SessionOutbox.enqueueRevocation` 接口和不可变事件模型；不提供空实现，不创建伪持久化 Bean。

事件模型测试不代表事务或发布测试。

`test-ding-components.ps1` 通过 SyncInput 21、Messages 29、SyncCursor 59、SessionOutbox 19项，合计128项，退出码0。初始化检查与差异检查通过。

当时数据库事务、NATS、HTTP/WSS 集成为 NOT_RUN，后续验证见当前交接。

## 同步输入与 SDK 对接补齐

核对甲 PR #10 的盘点文档，结果见[SDK 对接核对](ding-sdk-review.md)，不替代 GitHub 批准或客户端运行验证。

新增[同步接口说明](sync.md)与[集成用例](ding-integration-cases.md)。

修复 `SyncInput` 将 `1e2e3` 等非法后缀规范化成合法数字的风险，提交 `834f88a`。

新增 `SyncRequest`，校验解码后的两类请求、字段、UUID、版本、游标长度及精确整数分页参数。大整数先封顶再转换，不经 Double 丢失精度。未知版本映射426，其余输入错误为400。

基础组件阶段最终检查：

- SyncInput 27项
- Messages 29项
- SyncCursor 59项
- SessionOutbox 19项
- SyncRequest 40项

合计174项通过，退出码0。初始化与差异检查通过。

后续严格 JSON 入口、真实持久化、签名游标查询及同步授权验证已按 #12、#13、#14 实际交付推进，最终结果见文首。