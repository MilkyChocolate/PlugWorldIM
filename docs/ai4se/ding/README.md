# 丁的 AI4SE 五阶段证据

整理日期：2026-12-15。

负责人：丁（crimelody）。

工作范围：PW-01 #11、PW-06-A #12、PW-06-B #13、PW-07 #14、PW-08 #15。

历史开发使用 Codex/GPT 辅助，未明确记录的模型版本标记为未知。此前文档整理使用 Codex（GPT-6），本次更新使用 ChatGPT（GPT-6.2）。

本页依据项目真实提交、Issue、PR、测试报告及实际对话整理。历史提示采用可核对的脱敏摘要，不补造未保存的原始对话。AI 辅助审核不构成独立审批，丁负责技术取舍、作者自查及最终交付。各成员的测试与远端 CI 分别记录，不重复累计。

## 一、AI4SE 五阶段记录

### 1. 需求分析（Requirements）

关联任务：[#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11)。

**任务提示与 AI 产物：** 盘点消息发送、ACK、Outbox、WSS、同步正反例及 SDK 对接要求。AI 辅助梳理模块依赖、职责划分和验收边界。

**人工取舍：**

- 丁负责消息事务、Outbox 与增量同步。
- 公共鉴权及 Gateway 入口由乙负责，数据库迁移及好友、群事件生产者由丙负责，桌面及 SDK 由甲负责。
- 区分基础契约、组件测试与真实服务联验，不将需求盘点等同于功能验收。

**提交与验证：**

- [0c3f664](https://github.com/MilkyChocolate/PlugWorldIM/commit/0c3f664)：阶段计划及[需求盘点](../../ding-inventory.md)。
- [PR #32](https://github.com/MilkyChocolate/PlugWorldIM/pull/32)：基础组件合入 main `a786172`。
- 合并后174项组件检查及15项隔离检查通过。
- #11 已关闭。

### 2. 设计与规划（Design and Planning）

关联任务：[#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)、[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14)。

**任务提示与 AI 产物：** 设计事务性 Outbox、可靠发布、消息幂等、稳定用户事件前缀及连续历史分页。AI 辅助分析锁序、事务边界、事件字段与跨模块依赖。

**人工取舍：**

- 使用同源 Spring 事务，统一用户锁与会话锁顺序。
- Outbox 在业务事务内写入，传输确认后标记发布完成。
- 使用用户绑定 HMAC 签名游标，保障稳定前缀和分页连续性。
- 好友、群业务事件由丙对应 Mapper 唯一写入，丁不新增重复生产者。
- 成员事件使用平级 `userId` 表示受影响成员。
- 经团队确认，本期保留 sync 1.0 与现有 HTTP 错误映射，当前有效群成员可读取完整历史。
- 明确失权、离线撤权、独立成员移除及自动复权延期，不新增协议版本、历史授权起点或 DDL。

**提交与验证：**

- [b15d9b4](https://github.com/MilkyChocolate/PlugWorldIM/commit/b15d9b4)：撤销事件契约。
- [01e67a2](https://github.com/MilkyChocolate/PlugWorldIM/commit/01e67a2)：成员事件投影约定。
- [0991825](https://github.com/MilkyChocolate/PlugWorldIM/commit/0991825)：正式同步契约定稿。
- 团队最终授权范围与接口决策见 #14。

### 3. 实现（Implementation）

关联任务：[#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)、[#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13)、[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14)。

**任务提示与 AI 产物：** 完成真实会话撤销、消息持久化、幂等回执、自动事件发布、用户事件及会话历史查询。AI 辅助代码实现、测试设计和差异检查。

**人工取舍：**

- 复用既有鉴权、Core/Gateway 接口、Mapper/XML 及正式数据库结构。
- 消息、会话序号及 Outbox 同事务提交，成功 ACK 在事务提交后发送。
- 相同 conversationId/requestId 重试返回原始回执，不同发送者或正文明确冲突。
- 周期发布组件支持防重叠、失败重投、停止等待及崩溃恢复。
- 同步保留历史消息原始 requestId，严格检查访问权限和分页连续性。
- 作者负责应用补丁、代码检查、测试、提交及最终方案确认。

**主要交付：**

| PR | 合并提交 | 内容 |
| --- | --- | --- |
| [#32](https://github.com/MilkyChocolate/PlugWorldIM/pull/32) | `a786172` | 消息、同步与 Outbox 基础组件 |
| [#37](https://github.com/MilkyChocolate/PlugWorldIM/pull/37) | `d1f9442` | 会话撤销事务及数据库接线 |
| [#51](https://github.com/MilkyChocolate/PlugWorldIM/pull/51) | `32f92a7` | 自动调度、停止及恢复 |
| [#61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61) | `31b2bd6` | 消息事务、幂等及自动发布 |
| [#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) | `8d70c3a` | 增量同步、权限测试及正式契约 |

代表性实现提交：[3c44bbc](https://github.com/MilkyChocolate/PlugWorldIM/commit/3c44bbc)、[31611f5](https://github.com/MilkyChocolate/PlugWorldIM/commit/31611f5)。

### 4. 测试与评审（Testing and Review）

关联任务：[#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13)、[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14)、[#15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15)。

**任务提示与 AI 产物：** 验证真实 PostgreSQL 事务、并发重试、故障回滚、NATS 重投、成员授权、同步分页及 ACK 丢失恢复。AI 辅助分析测试覆盖、定位问题、设计回归场景及核对 CI 报告。

**人工取舍：** 使用真实数据库和消息代理验证业务行为，区分模拟测试、真实服务测试、安装版联合验收及 CI，不以 GPT 自查代替实际验证。

#### 丁侧验证

| 对应提交或阶段 | 验证结果 |
| --- | --- |
| `32f92a7` | 真实 PostgreSQL/NATS 9/9 通过 |
| #61 消息事务阶段 | Java verify 254/254 通过，退出码 0 |
| `b3edeef` | 最终候选定向测试 16/16 通过，退出码 0 |
| `3dce092` | 同步专项及相关回归 37/37 通过 |
| `2ab7c09` | 新增重新入群历史定向测试 1/1 通过 |
| 最终契约整理阶段 | 相关七套测试 40/40 通过，完整本地统一验证存在环境限制 |

同步阶段使用 Windows x64、JDK 25.0.5（目标 Java 21）、Maven 3.9.9 及 PostgreSQL 16.16。

`3dce092` 的37项与 `2ab7c09` 新增1项构成累计38项阶段证据，不代表单次完整运行。

相关命令、测试环境及实际提交见 [#61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61)、[#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) 和[同步说明](../../sync.md)。

#### 最终远端验证

| 验证对象 | 结果 |
| --- | --- |
| 最终候选 `0991825` | Java CI 279/279，Bootstrap 通过 |
| 合并提交 `8d70c3a` | Java CI 26套279/279，Bootstrap 通过 |

最终候选与合并提交文件树一致。主线报告失败、错误、跳过均为0。

实际包含 SyncPostgresTest 13项、SyncPagesTest 4项、SyncEntryTest 2项、MessagePostgresTest 11项及 NatsMessagePublisherIT 2项。

验证链接：

- [最终候选 Java CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49553781121)
- [main Java CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49556923975/job/152593652678)
- [main Bootstrap](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49556924001)

最终候选 JAR SHA-256：

`2640DAE8F29E2816BAAEB38A14CD725DFB854747450D734D9AED58BDF2D201E9`

主线 JAR SHA-256：

`9B494C924A317A952488CC60C5216461D3E9C9A345B94EE041B6F66A3481BEE1`

#### 跨成员联合验收

| 负责人 | 证据 | 验证范围 |
| --- | --- | --- |
| 甲 | [#75](https://github.com/MilkyChocolate/PlugWorldIM/issues/75)、[#77](https://github.com/MilkyChocolate/PlugWorldIM/issues/77) | 丢 ACK 重试、消息去重、NATS 恢复、群成员授权及消息顺序 |
| 甲 | [#84](https://github.com/MilkyChocolate/PlugWorldIM/issues/84) | 跨连接历史归并、101条消息跨页及 SQLite 写入失败后的进度恢复 |
| 甲 | [#86](https://github.com/MilkyChocolate/PlugWorldIM/issues/86)、[#87](https://github.com/MilkyChocolate/PlugWorldIM/issues/87) | 真实 Windows NSIS、默认 TLS、WSS 收发、事务回滚及安装版发送侧 Retry |
| 甲 | [#88 正式验收](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518) | main `4348f3c` 的安装版 AT-01 至 AT-06 全部通过；客户端102项、Java专项31项通过，四份 Swagger 文档验证通过 |
| 乙 | [#63](https://github.com/MilkyChocolate/PlugWorldIM/pull/63)、[#67](https://github.com/MilkyChocolate/PlugWorldIM/pull/67) | WSS 严格解析、提交后 ACK 及授权投递 |
| 乙 | [#14 HTTP 专项](https://github.com/MilkyChocolate/PlugWorldIM/issues/14#issuecomment-7736177274) | JDK 21、真实 PostgreSQL 与默认双角色入口专项1/1通过，退出码0 |
| 乙 | [#90](https://github.com/MilkyChocolate/PlugWorldIM/pull/90) | 同步专项19/19及必查报告缺失拒绝验证通过 |
| 丙 | [#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22)、[#60](https://github.com/MilkyChocolate/PlugWorldIM/pull/60) | 六服务部署、自动撤销发布及恢复验收8/8通过 |
| 丙 | [#19](https://github.com/MilkyChocolate/PlugWorldIM/issues/19)、[#89](https://github.com/MilkyChocolate/PlugWorldIM/pull/89) | 数据库读侧证据核对、正式同步 OpenAPI 与 Swagger 接入 |

以上均保留实际测试版本及验证边界，不计为丁的独立本机测试。

### 5. 交付（Delivery）

**任务提示与 AI 产物：** 用户要求完成正式同步契约、核对最终差异与 CI、整理跨模块交接及 AI4SE 证据。AI 辅助核对 GitHub 实际状态、整理交付记录与风险说明。

**人工取舍：**

- 保留已经确认的 sync 1.0 契约，不扩大本期实现范围。
- 普通 Git 操作、测试执行、PR 更新和 Issue 管理由作者人工完成。
- 依据实际测试版本及个人职责范围结项，不提前确认其他成员尚未完成的工作。

**交付结果：**

- #11、#12、#13、#14、#15 均已关闭。
- #85 最终契约提交 `0991825` 已合入 main `8d70c3a`。
- main `8d70c3a` Java CI 279/279通过，Bootstrap 通过。
- #19 数据库读侧证据交接完成。
- 正式同步 OpenAPI 已交丙，#89 合入 main `4348f3c`，#26 已关闭。
- 甲已在 `4348f3c` 完成正式安装版六场景验收及四份 Swagger 文档验证。
- 乙的 #90 已合入 main `9031595`，同步测试必查报告配置已进入主线。
- 本次文档更新的验证结果及提交 SHA 待实际执行后补录。

## 二、关键问题、修正措施与验证结果

### 1. 发布调度器与既有停止契约兼容性

**问题发现：** 新增消息发布调度器的共享停止时限错误文字与既有撤销组件不一致，导致撤销集成测试出现回归。

**原因分析与修正：** AI 辅助检查消息及撤销生命周期的共享约定。采用与既有契约一致的错误文字，保留原有停止行为和测试要求。

**复测结果：** 对应撤销集成测试3/3通过，#61 最终候选定向测试16/16通过，退出码0。

证据：[PR #61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61)。

### 2. Git 上游绑定与分支同步

**问题发现：** 功能分支错误绑定上游，同步操作产生意外合并提交。

**原因分析与修正：** AI 辅助核对分支历史及远端状态。丁保留备份分支、解除错误上游绑定，并在个人功能分支执行 rebase。

**验证结果：** range-diff 用于核对变基前后的开发差异，未改写 main。同步及相关回归37/37通过，最终候选通过 CI 并正常合并。

证据：[PR #85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85)。

### 3. 主线 CI 工具下载限流

**问题发现：** #85 合入后，main Java CI 前两次在准备验证工具阶段因 HTTP 429 退出，未进入编译及测试。

**原因分析与处置：** AI 辅助核对 CI 日志，确认异常发生于 Maven 下载阶段。保留业务代码、验证要求及失败记录，不进行无依据的代码修订。

**复测结果：** 第三次运行完成工具下载及校验，Java CI 26套279/279通过，失败、错误、跳过均为0；Bootstrap 通过。

证据：[main Java CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49556923975)、[#14 主线复核](https://github.com/MilkyChocolate/PlugWorldIM/issues/14#issuecomment-7738165875)。

### 4. 本地统一验证的环境限制

最终契约整理阶段，丁侧本地统一 Java 验证因六套好友及群业务测试的数据库身份初始化异常退出1。相关七套测试40/40通过，但完整本地验证不得记为通过。

现有日志未确认具体根因，不声明本地环境问题已经修复。

**验证处置与交付依据：** 保留原始记录，不跳过测试或降低公共验证要求。最终候选及合并提交均通过远端完整 Java CI 279项验证，另有甲乙的独立环境测试和真实安装版验收证据。

上述证据用于完成交付验证，不将远端成功表述为本地环境修复成功。

## 三、交付状态与职责边界

| 任务 | 状态 |
| --- | --- |
| #11 需求盘点与基础契约 | CLOSED |
| #12 会话撤销 Outbox | CLOSED |
| #13 消息事务、幂等及 WSS 接线 | CLOSED |
| #14 增量同步与正式契约 | CLOSED |
| #15 ACK 丢失与幂等联合验证 | CLOSED |
| #19 数据库读侧交接 | CLOSED |
| #26 同步 OpenAPI 与 Swagger 接入 | CLOSED |

### 后续协作事项

- 乙的 [#90](https://github.com/MilkyChocolate/PlugWorldIM/pull/90) 已合入 main `9031595`，SyncPostgresTest、core.im.SyncPagesTest 两项必查报告配置已交付。乙侧专项19/19及报告缺失拒绝验证通过，合并后 main Java CI 与 Bootstrap 均通过。
- 甲已在 [#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518) 发布 main `4348f3c` 的正式验收结果，AT-01 至 AT-06 全部通过，四份 Swagger 文档验证通过。HTTP 集成选中8项通过，HTTP 06 未运行。#88 最终结项与制品交接由甲维护。
- 全组继续完成 PW-10 英文报告、20分钟全员英文展示及 ZIP 解压复现。

以上事项按对应负责人跟踪，不重复计为丁的独立开发任务。

## 四、协议限制、回退与文档验证

### 协议与数据边界

本期保留 sync 1.0、当前有效群成员完整历史授权及既有 HTTP 错误映射。

明确失权、离线撤权、独立成员移除和自动复权按团队确认延期。普通403、503、快照缺项及临时异常不构成永久失权信号。持续不可读的用户事件可能阻塞同步；开放退群或成员移除功能前需完善相关权限机制并联合验收。

详细契约见[同步约定](../../sync.md)及[WSS 约定](../../wss.md)。

### 回退与数据风险

如需回退，应通过独立 revert PR 处理，不直接改写 main。

消息及 Outbox 回退需考虑已提交消息和待发布事件的处理责任；同步回退需考虑签名游标、客户端历史及连续位置的兼容性。本期无新增数据库迁移，不直接删除历史消息或重置客户端进度。

### 文档验证

本次文档修订采用以下检查入口：

```powershell
git diff --check
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-bootstrap.ps1
```

文档验证结果、退出码及提交 SHA 在实际执行后补录。

本次整理不重新执行 Java、PostgreSQL 或 NATS 测试，不提前声明课程最终交付通过。

后续补录 AI 提示须注明来源和日期，不公开私有凭据、本地来源文件及未经许可的历史关联。