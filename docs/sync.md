# HTTPS 增量同步接线约定

状态：sync 1.0 契约已按团队确认的交付范围及乙确认的现行 HTTP 错误映射定稿。

[#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) 已合入 main `8d70c3a`，包含契约提交 `0991825`。真实 Core 查询复用现有 HTTP、鉴权、SyncInput/SyncRequest/SyncCursor。

最终候选及合并提交的 Java CI 均为279/279，Bootstrap 通过。#14 已按本期职责范围关闭。后续 Swagger 接入与测试必查报告配置分别由 #89、#90 交付。

下文保留各候选的实际测试版本。远端 CI、丁侧本机复测及甲乙丙独立验证分别记录。

两个入口均为 HTTPS POST：`/v1/sync/user` 和 `/v1/sync/conversation`。仅通过 Authorization Bearer 传递凭据，不接受 URL/query/body 凭据或查询参数。用户身份由当前有效会话取得，不能信任请求中的用户 ID。

## 请求与输入

```json
{"syncVersion":"1.0","type":"sync.user.request","requestId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","cursor":"0","limit":100}
```

```json
{"syncVersion":"1.0","type":"sync.conversation.request","requestId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","conversationId":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","afterSeq":0,"limit":100}
```

不得缺字段或增加字段。UUID 使用完整格式。limit 接受任意正整数，有效值先封顶到100再转为有限整数。afterSeq 接受任意非负整数；超过数据库 signed64 上界的值可安全封顶为 Long.MAX_VALUE，用于 `seq > afterSeq` 查询，但必须先核验成员权限，且不得计算溢出的 `afterSeq + 1`。

入口依次拒绝查询参数/无法解析的 JSON、执行鉴权，再验证版本、结构、游标及成员权限。SyncRequest 负责鉴权后的结构和数值验证，不负责 HTTP 处理。未知字符串版本为426 / PROTOCOL_VERSION_UNSUPPORTED；其他格式错误为400 / VALIDATION_FAILED。

JSON 解码器必须保留数值精度（BigInteger/BigDecimal 或精确整数类型），不能先转 Double。SyncInput 只能规范化数字并限制输出缓冲区，不能替代完整 JSON 语法、重复键、尾随内容和总输入大小校验。

既有 HTTP 严格解析测试由 SyncEntryTest 覆盖；第一阶段合并 PR #79 的测试后，本地复测2/2通过。乙在 #14 的真实双角色 HTTP 专项另确认65536字节请求进入 Core、65537字节返回413及现行错误映射。

## 用户分页

返回字段为 syncVersion、type=sync.user.page、requestId、events、nextCursor、hasMore。

每个事件包含 eventId、cursor、kind、subjectId、revision。项目支持 friend.changed、conversation.changed、membership.changed，不返回消息、会话撤销或插件事件。

`membership.changed` 另须包含与 subjectId 平级的 `userId`，表示受影响成员，subjectId 保持 conversationId。

服务端从事件 payload.userId 投影，不得用接收账号或当前绑定账号替代。缺失或非法成员 UUID 是存储事件错误：整页失败，不跳过该事件、不返回成功空页、不签发推进后的 nextCursor。现行 HTTP 错误映射已经乙确认，不将存储错误伪装成客户端请求错误。

```json
{"kind":"membership.changed","subjectId":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","userId":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","revision":1,"eventId":"dddddddd-dddd-4ddd-8ddd-dddddddddddd","cursor":"服务器签发的不透明令牌"}
```

客户端按（当前账号、kind、conversationId、受影响成员 userId）比较成员版本，按（当前账号、eventId）去重，不比较同一会话中不同成员的 revision。

新版本触发重新读取有权访问的成员快照；快照分页拉齐并校验成功后，整页数据和用户游标同事务提交。缺少标识、授权或快照校验失败时保留先前游标。

数据库与 HTTP 专项已通过；#84 已验证真实成员事件及快照获取。丙的既有 writer 无需重复实现或新增迁移。

初始 cursor 为字符串 `0`；其余为服务器签发并绑定用户的令牌。

SyncRequest 仅检查字符串长度1–256，随后必须调用 SyncCursor 核验签名/归属，并在数据库确认事件存在。客户端不得解析或比较游标大小。

每页最多 effectiveLimit 个事件，额外读取一条以判断 hasMore。非空页 nextCursor 等于最后一个事件的 cursor；空页保留输入 cursor，hasMore=false。

必须保证已提交事件前缀稳定，不能只依赖全局递增 ID 而跳过并发晚提交的事件。

读侧使用 READ COMMITTED，在独立语句锁定当前用户并重验会话后，再确认输入游标属于该用户的可同步事件、查询有序前缀；writer 必须在分配该用户游标前取得相同锁。探测行也接受严格校验，探测行损坏时整页失败。

**1.0 失权限制：** 当前 SDK 严格拒绝额外事件字段。

会话不存在（存储不一致）与会话存在但当前成员权限不可用在 Core 内部区分，均返回通用 HTTP 500（仅 requestId），不返回成功页或 nextCursor；包括不可读的探测行。

普通403、503、快照缺项和临时故障不是明确永久失权信号，不能据此清理本地历史、跳过事件或推进游标。

若用户页或必要快照失败，客户端保留失败页的原游标和已提交状态，重取该页；未确认请求不自动重发。

持续不可读的事件可能阻塞后续用户事件和本轮其他会话历史补拉，不能将无限重试视为已完成失权处理。

单个会话历史的普通403仅使该会话本轮不可用，其他会话可继续。

本期明确延期失权、离线缓存撤权、独立成员移除及自动复权机制；开放退群或移除功能前须统一完善权限机制并联合验收。

## 会话分页

返回字段为 syncVersion、type=sync.conversation.page、requestId、conversationId、messages、hasMore。

每条消息包含 conversationId、seq、messageId、senderId、requestId、createdAt、content。

核验当前成员资格，不存在或无权访问的会话统一返回403 / AUTHORIZATION_DENIED。

消息从 afterSeq 后按连续序号返回，缺口应明确失败，不能返回伪成功页。

超过当前已提交头部时返回空页且 hasMore=false；下一页使用本页最后一个 seq。

以用户锁 → 会话行锁的顺序锁定当前授权与 `next_seq`，已提交头部为 `next_seq - 1`；按头部计算应读数量（含探测行），逐条校验连续序号，不将查询 requestId 覆盖消息原始 requestId。

**本期历史授权范围：** 查询按当前有效成员资格及 afterSeq 过滤，不设加入时间或历史授权起点。

当前有效群成员可读取完整群历史，包括首次加入前和重新加入前（含离群期间）的消息；非成员、已退出成员及失效会话必须拒绝在线访问。

#84 已验证首次加入前403、加入后从0补齐完整历史。

`2ab7c09` 增加的重新入群服务端定向测试已通过，最终候选及主线完整 Java CI 亦通过。该测试不代表客户端自动复权已实现。

首次从0开始，已有记录从当前账号该会话已提交的连续位置续读，不跳过缺口。

## 响应与客户端事务

成功与规范错误回显合法的请求 requestId；无法解析或非法 ID 时入口生成新的 UUID。

响应设置 Cache-Control: no-store，不含凭据。未知服务错误正常失败，不伪造空页、错误码或推进游标。

甲的客户端应在同一个本地事务内保存整页数据和连续进度；失败则一起回滚。

按 hasMore 继续拉取直到终止页，不设置任意总页数上限。重复页不产生重复消息。

服务端分页与权限已通过真实 PostgreSQL 专项测试；#84 已验证客户端用户页、会话页提交失败后的回滚与重取。

## 验证与 HTTP 文档

定稿的 sync 1.0 OpenAPI 位于 `contracts/http/sync.openapi.json`，描述当前查询与既有错误映射。

成功、空页及错误示例仅作结构说明；示例游标不是可用签名，不得作为实际请求凭据。

未引入1.1、新错误码、数据库迁移或快照接口。

### 丁侧候选验证

候选 `3dce092` 本机复测：

- SyncPagesTest 4/4
- SyncPostgresTest 12/12
- SyncEntryTest 2/2
- RoleAssemblyTest 5/5
- MessagePostgresTest 11/11
- CoreOutboxWiringTest 3/3

共37/37，失败、错误、跳过均为0。BUILD SUCCESS（2026-12-15 17:19:15 +08:00），未单独采集进程数值退出码。

`2ab7c09` 补充重新入群定向测试，通过1/1。隔离数据库模拟离群，实际加人业务恢复成员资格，验证重新入群后的完整历史授权。

累计38/38为两个阶段的验证证据，不代表单次完整回归，也不能与上述37项再次相加。

### 最终候选与主线验证

最终契约提交 `0991825` 与合并提交 `8d70c3a` 文件树一致。

最终候选 Java CI 279/279，Bootstrap 通过。

main Java CI 第三次运行26套279/279，失败、错误、跳过均为0。报告包含 SyncPostgresTest 13项、SyncPagesTest 4项及 SyncEntryTest 2项。

前两次 Maven 下载 HTTP 429 未进入编译及测试，第三次运行成功，下载阻塞解除。

- [最终候选 Java CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49553781121)
- [main Java CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49556923975/job/152593652678)
- [main Bootstrap](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49556924001)
- [#14 主线复核](https://github.com/MilkyChocolate/PlugWorldIM/issues/14#issuecomment-7738165875)

丁的本地统一验证限制见[AI4SE 记录](ai4se/ding/README.md)。远端成功结果不记作丁本机完整复测。

### 客户端联合验证

甲 #84 的独立证据（#85 候选 `3dce092`，桌面 main `06f593c`）：真实 Caddy HTTPS/WSS、Gateway/Core、PostgreSQL、NATS、文件 SQLite；Windows Edge 桌面构建以临时桥接替代 Tauri IPC。

已验证真实用户事件及快照、断线补齐、首次 ACK 丢失后的历史归并且无需重发、101条消息100+1分页与第二页故障后从100续读、首次入群前拒绝和入群后完整读取。

两端101行，数据库101条消息及101条已发布关联事件，next_seq=102。

该候选证据不计为安装版验收或明确失权/自动复权验证。

甲 #88 的首次入群安装版补验基于 `2ab7c09`，验证入群前本地隔离、入群后历史补齐及重复同步去重。

甲随后在 main `4348f3c` 完成真实 Windows 安装版 AT-01 至 AT-06 正式验收，覆盖成员权限、消息收发、离线历史、ACK 重试、事务回滚和断线补齐。

证据：[正式安装版验收](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518)。

### Swagger 接入与必查报告

丙的 [#89](https://github.com/MilkyChocolate/PlugWorldIM/pull/89) 已合入 main `4348f3c`，完成正式同步 OpenAPI 静态路由、Swagger 第四份文档、只读挂载及对应验证入口。#26 已关闭。

甲在同提交验证四份 OpenAPI 文档的真实 HTTPS 响应、内容摘要及 Swagger 交互。同步 user/conversation 均有实际调用正例与错误路径证据。HTTP 集成选中8项通过，HTTP 06 未运行。

乙的 [#90](https://github.com/MilkyChocolate/PlugWorldIM/pull/90) 已合入 main `9031595`，SyncPostgresTest、core.im.SyncPagesTest 两项必查报告配置已交付。乙侧专项19/19及报告缺失拒绝验证通过，合并后 main Java CI 与 Bootstrap 均通过。

#14 已关闭。本期同步实现与正式契约完成，不扩展既定失权边界。最终课程交付及后续协议扩展另行跟踪。