# HTTPS 增量同步接线约定

状态：#14 候选实现提供 Core `SyncService`、`SyncMapper` 及两类真实分页查询，并复用已交付的 HTTP、鉴权、SyncInput/SyncRequest/SyncCursor。第一阶段本地提交 `8d088b4`（基线 `f43bb81`）在 Windows / Maven 3.9.9 / JDK 25（编译 release 21）下专项 14/14、相关回归 19/19 通过；新增失权协议尚未定案，后续增量改动、完整回归、Java 21 运行时、部署和客户端联调仍待验证。不得将阶段性证据视为最终验收通过。

两个入口均为 HTTPS POST：`/v1/sync/user` 和 `/v1/sync/conversation`。仅通过 Authorization Bearer 传递凭据，不接受 URL/query/body 凭据或查询参数。用户身份由当前有效会话取得，不能信任请求中的用户 ID。

## 请求与输入

```json
{"syncVersion":"1.0","type":"sync.user.request","requestId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","cursor":"0","limit":100}
```

```json
{"syncVersion":"1.0","type":"sync.conversation.request","requestId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","conversationId":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","afterSeq":0,"limit":100}
```

不得缺字段或增加字段。UUID 使用完整格式。limit 接受任意正整数，有效值先封顶到 100 再转为有限整数。afterSeq 接受任意非负整数；超过数据库 signed64 上界的值可安全封顶为 Long.MAX_VALUE，用于 `seq > afterSeq` 查询，但必须先核验成员权限，且不得计算溢出的 `afterSeq + 1`。

入口依次拒绝查询参数/无法解析的 JSON、执行鉴权，再验证版本、结构、游标及成员权限。SyncRequest 负责鉴权后的结构和数值验证，不负责 HTTP 处理。未知字符串版本为 426 / PROTOCOL_VERSION_UNSUPPORTED；其他格式错误为 400 / VALIDATION_FAILED。

JSON 解码器必须保留数值精度（BigInteger/BigDecimal 或精确整数类型），不能先转 Double。SyncInput 只能规范化数字并限制输出缓冲区，不能替代完整 JSON 语法、重复键、尾随内容和总输入大小校验。既有 HTTP 严格解析测试由 SyncEntryTest 覆盖；第一阶段合并 PR #79 的测试后，本地复测 2/2 通过。

## 用户分页

返回字段为 syncVersion、type=sync.user.page、requestId、events、nextCursor、hasMore。每个事件包含 eventId、cursor、kind、subjectId、revision。项目支持 friend.changed、conversation.changed、membership.changed，不返回消息、会话撤销或插件事件。

`membership.changed` 另须包含与 subjectId 平级的 `userId`，表示受影响成员，subjectId 保持 conversationId。服务端从事件 payload.userId 投影，不得用接收账号或当前绑定账号替代。缺失或非法成员 UUID 是存储事件错误：整页失败，不跳过该事件、不返回成功空页、不签发推进后的 nextCursor。HTTP 错误映射由乙接线，不将存储错误伪装成客户端请求错误。

```json
{"kind":"membership.changed","subjectId":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","userId":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","revision":1,"eventId":"dddddddd-dddd-4ddd-8ddd-dddddddddddd","cursor":"服务器签发的不透明令牌"}
```

客户端按（当前账号、kind、conversationId、受影响成员 userId）比较成员版本，按（当前账号、eventId）去重，不比较同一会话中不同成员的 revision。新版本触发重新读取有权访问的成员快照；快照分页拉齐并校验成功后，整页数据和用户游标同事务提交。缺少标识、授权或快照校验失败时保留先前游标。此处确认响应契约；第一阶段查询已投影该字段，数据库与 HTTP 专项已通过；客户端联调尚待执行。丙的既有 writer 无需重复实现或新增迁移。

初始 cursor 为字符串 `0`；其余为服务器签发并绑定用户的令牌。SyncRequest 仅检查字符串长度 1–256，随后必须调用 SyncCursor 核验签名/归属，并在数据库确认事件存在。客户端不得解析或比较游标大小。

每页最多 effectiveLimit 个事件，额外读取一条以判断 hasMore。非空页 nextCursor 等于最后一个事件的 cursor；空页保留输入 cursor，hasMore=false。必须保证已提交事件前缀稳定，不能只依赖全局递增 ID 而跳过并发晚提交的事件。候选读侧使用 READ COMMITTED，在独立语句锁定当前用户并重验会话后，再确认输入游标属于该用户的可同步事件、查询有序前缀；writer 必须在分配该用户游标前取得相同锁。探测行也接受严格校验，探测行损坏时整页失败。

**待定失权边界：** 当前 1.0 SDK 严格拒绝额外事件字段，候选未增加 `access=REVOKED` 或新业务码。对于已失去访问权的 conversation.changed / membership.changed（包含探测行），候选整页返回现有通用服务失败，不返回事件或推进后的游标；这只是保守阻塞，不是完整失权恢复。甲乙丙须确认可区分的确定失权信号、快照竞态、原子清理及复权，再解除该阻塞。临时故障不能推断为确定失权。

## 会话分页

返回字段为 syncVersion、type=sync.conversation.page、requestId、conversationId、messages、hasMore。每条消息包含 conversationId、seq、messageId、senderId、requestId、createdAt、content。

核验当前成员资格，不存在或无权访问的会话统一返回 403 / AUTHORIZATION_DENIED。消息从 afterSeq 后按连续序号返回，缺口应明确失败，不能返回伪成功页。超过当前已提交头部时返回空页且 hasMore=false；下一页使用本页最后一个 seq。候选以用户锁 → 会话行锁的顺序锁定当前授权与 `next_seq`，已提交头部为 `next_seq - 1`；按头部计算应读数量（含探测行），逐条校验连续序号，不将查询 requestId 覆盖消息原始 requestId。

## 响应与客户端事务

成功与规范错误回显合法的请求 requestId；无法解析或非法 ID 时入口生成新的 UUID。响应设置 Cache-Control: no-store，不含凭据。未知服务错误正常失败，不伪造空页、错误码或推进游标。

甲的客户端应在同一个本地事务内保存整页数据和连续进度；失败则一起回滚。按 hasMore 继续拉取直到终止页，不设置任意总页数上限。重复页不产生重复消息。第一阶段服务端分页与权限已通过真实 PostgreSQL 专项测试；客户端原子写入和联调仍待验证。

## 候选验证与 HTTP 文档

候选 OpenAPI 位于 `contracts/http/sync.openapi.json`，仅描述当前 1.0 查询和既有错误映射，不代表正式失权契约或 Swagger UI 已接入。第一阶段 `SyncPagesTest` 3/3、`SyncPostgresTest` 9/9 与 `SyncEntryTest` 2/2 通过。第二阶段在内部区分会话不存在（存储不一致）和会话存在但当前成员权限不可用（仍返回既有通用 500，不构成失权信号），并补充实际群生产者的提交等待、分页、入群/失权/恢复边界和换连接历史找回验证；新增测试尚未执行，不计入第一阶段通过数。甲负责 SDK/桌面恢复，乙负责公共装配/CI 确认，丙负责 Swagger 接入。
