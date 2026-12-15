# 鉴权、好友、私聊、群与同步 HTTP 用法

默认入口 `https://localhost:8443`；使用当前部署的 Caddy CA 验证 TLS，见[部署说明](../deploy/README.md)。[Swagger UI](swagger/README.md) 位于 `/docs/`，可切换[鉴权契约](../contracts/http/auth.openapi.json)、[好友契约](../contracts/http/friends.openapi.json)、[群/成员契约](../contracts/http/groups.openapi.json)和[同步契约](../contracts/http/sync.openapi.json)。选择当前 HTTPS 同源服务器，临时测试端口无需改契约。

先经 `POST /v1/auth/register` 注册三个独立测试账号 A、B、C；字段为 username、password、displayName，201 返回 user，不自动登录。经 `POST /v1/auth/login` 登录，字段为 username、password、clientType=`DESKTOP`、deviceId、protocolVersion=`1`、clientVersion。保存登录响应 tokens.accessToken 和 session.userId；登录响应没有 user。业务请求用 `Authorization: Bearer <accessToken>`，不得把凭据放入 URL、示例文件或日志。鉴权实现由乙维护，本轮契约据当前实现整理，乙已在 PR #80 完成源码与契约静态对照，确认六项接口及错误边界一致。

## 鉴权与用户资料

| 操作 | 输入与成功结果 | 重复、失败与凭据边界 |
| --- | --- | --- |
| POST /v1/auth/register | username 3–64 个 ASCII 字符，首位字母/数字，其后可含 `._-`；password 12–256、displayName 1–128 个 Unicode 码点；201 user | username 不区分大小写并存为小写，重复或大小写变体 409 USERNAME_ALREADY_EXISTS；不支持操作 requestId |
| POST /v1/auth/login | 上述登录字段；deviceId 1–256、clientVersion 1–64 码点；200 session、tokens、replacedExistingSession | 密码错误 401 AUTH_INVALID_CREDENTIALS；每次成功创建新 session、递增 epoch，替换旧 ACTIVE 会话，旧 access 变 stale、旧 refresh 撤销；不是幂等重放 |
| POST /v1/auth/refresh/native | refreshToken 1–8192 码点及同一 clientType/deviceId/clientVersion/protocolVersion；200 同样响应形状 | 无需 Bearer；deviceId 不符 401 AUTH_CLIENT_TYPE_MISMATCH 且不消费凭据。成功轮换 refresh，旧值重放 401 AUTH_REFRESH_REVOKED；sessionId/epoch 不变，旧的未过期 access 继续有效，同秒新 access 也可能相同 |
| POST /v1/auth/logout | 当前 Bearer；204 无 body | 事务提交撤销后成功；重复退出 401 AUTH_SESSION_REVOKED；旧 refresh 不能续期；不把无效凭据当退出成功 |
| GET /v1/users/me | 当前 Bearer；200 user | 只含 userId、username、displayName，不含密码哈希或 refresh |
| GET /v1/users/search?username=… | 当前 Bearer；唯一必需 username，格式同注册；200 users | 不区分大小写的精确匹配，0 或 1 项，可能是自己；不做前缀/模糊查询。重复/未知参数 400，先验 query 再验 Bearer |

注册、登录、刷新仅接受规定 JSON 字段，拒绝重复键、尾随 JSON 和非 JSON Content-Type；可带 Content-Type 参数。不 trim 密码、displayName、deviceId 或 clientVersion。clientType 只能为 DESKTOP，protocolVersion 为字符串且取值不是 `1` 时返回 426 PROTOCOL_VERSION_UNSUPPORTED（非字符串等结构错误先返回 400）。这三个入口目前不校验 query；me/logout 也不拒绝附加 query/body，不应在文档中虚构严格拒绝规则。

鉴权规范成功及 ApiFailure 拒绝带 no-store；拒绝的 requestId 每次都是新服务端跟踪 UUID，成功无 requestId，不能据此构造幂等重试。超出 65536 原始字节的请求由 Gateway 先返回空 413；重复 Authorization/Content-Type 头也可在 Gateway 提前得到非规范 400，均不能保证 CoreAuth 错误结构或 no-store。缺失/格式不符 Bearer 为 AUTH_REQUIRED，无效、过期、已撤销及被替换的 access 分别可能为 AUTH_TOKEN_INVALID、AUTH_TOKEN_EXPIRED、AUTH_SESSION_REVOKED、AUTH_SESSION_EPOCH_STALE。

tokens 中两个 ExpiresInSeconds 来自部署配置（默认 access 900 秒、refresh 2592000 秒），不在客户端写死。refreshToken 应进入操作系统安全存储，不能放 localStorage 或 URL。登录、轮换或退出收到超时/5xx 时无法确认是否已提交；不可假定旧 refresh 仍可用或盲目将旧凭据重试成功当作保障。基础设施失败不保证规范 JSON、requestId 或 no-store，不能当作空搜索或成功鉴权。

## 好友与群

| 操作 | 输入与成功结果 | 重试与拒绝 |
| --- | --- | --- |
| GET /v1/friends | 无 body/query；200 friends 完整双向列表，按 username C 排序后 userId 排序 | 失败不覆盖客户端缓存；不是分页入口 |
| PUT /v1/friends/{friendUserId} | 无 body/query；首次 201/created=true，重放或反向添加 200/created=false；friendshipId=directConversationId | 同账号与目标重试；normalizedPair 及 memberUserIds 是 UUID 升序的两个账号；未知目标 404、自身 422、不一致持久状态 409 |
| POST /v1/groups | JSON requestId、memberUserIds；原始数组 1–100 个 UUID，不含自己；201 包括创建人和初始成员、会话 UUID、原始 createdAt | actor/CREATE/requestId 去重；同规范化目标重放原始 201，不同目标 409；当前会话/好友授权重验 |
| POST /v1/groups/{conversationId}/members | 同一请求形状；200 的 addedMemberUserIds 仅含实际新增/恢复成员，可为空 | actor/ADD/conversation/requestId 独立键；任何当前成员可邀请自己的好友；非成员、DIRECT、未知会话或任一非好友目标统一 403 |
| GET /v1/conversations | 必需 requestId；limit 默认 100、1–100；200 当前可见会话的活跃成员行 | 后续同时带 afterConversationId/afterMemberUserId；按 UUID 二元组递增；继续到 hasMore=false，不设总页数上限 |

群 JSON 必须只有 requestId、memberUserIds；不接受 query、重复 JSON 字段、尾随值、非 JSON Content-Type 或超过 16384 字节的 body。UUID 大小写可接受并规范化；先检查原始数组数量，再排序去重。创建人与目标不同，目标必须是当前好友；混合有效和无效目标整批拒绝。成功仅在事务提交后发出；群、成员、不可变回执与 user_sync_events 同事务，不创建消息。

错误包含 requestId 和 error.code/message。GroupsHttp 成功解析并绑定合法 requestId 后（例如空成员数组、当前权限不符、操作冲突）回显原 UUID；绑定前的缺失/格式错误 Bearer、非法 JSON、额外 body 字段或未知/重复 query 产生新的服务端跟踪 UUID。好友接口没有客户端 requestId，错误 UUID 是服务端跟踪号。客户端不能把新跟踪号用作写操作重试身份。结构正确但无效 token 会在后续鉴权阶段拒绝，此时通常已绑定原 requestId，不能与 Bearer 头格式错误混为一类。

业务成功及契约拒绝带 Cache-Control: no-store。没有响应、超时或 500 不能证明事务回滚，群操作必须用原身份与原目标重试。400 VALIDATION_FAILED、401 AUTH_*、403 AUTHORIZATION_DENIED、409 GROUP_REQUEST_CONFLICT 均不能当空列表或成功。

Gateway、上游连接或数据库不可用时，客户端可能先收到基础设施 5xx，例如 Gateway 的上游请求超时先于 Core 数据库失败响应。这类响应可能没有规范业务错误结构、Cache-Control 或原操作 requestId，不能据此推断 Core 是否已绑定请求或事务是否回滚。客户端仍保留原始 requestId 和目标集合重试，恢复后核对原始结果；不能从非规范错误里生成新操作，也不能把它当成功或空结果。正常到达业务适配器的契约拒绝仍遵守上述结构、no-store 与绑定回显规则。

成员分页每页重新鉴权；游标只定位，不授予权限。边界必须当前可见且活跃，否则 400，重新从头扫描。每页是当前提交视图，不是跨页冻结快照；游标前的并发写入需要后续完整刷新，不能丢弃扫描中的失效通知，也不能把终页视为未来写入已同步。旧事件排队后失权按已确认的 sync 1.0 限制处理，详见下节。

## 增量同步与消息历史

正式 OpenAPI 由丁在 [#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) 交付，详细语义见 [同步约定](sync.md)。两项 POST 均需当前有效 Bearer，无 query；请求固定 syncVersion="1.0"，requestId 为 UUID，limit 为正整数并由服务端封顶 100。

| 操作 | 输入与成功结果 | 分页 |
| --- | --- | --- |
| POST /v1/sync/user | type=sync.user.request、cursor；200 events、nextCursor、hasMore | 首次 cursor="0"；续页使用上一成功页的 nextCursor，游标不透明且绑定账号 |
| POST /v1/sync/conversation | type=sync.conversation.request、conversationId、afterSeq；200 messages、hasMore | 首次 afterSeq=0，续页使用已提交的连续 seq；消息保留原始发送 requestId |

当前有效群成员可以读取完整历史（包括入群前及离群期间）；非成员、已退出成员和失效会话拒绝在线访问。普通 403/503、快照缺项不是永久失权；失败页不推进游标或本地连续进度，不静默跳过，不承诺离线撤权。明确失权、独立成员移除、自动复权延期。成功及 Core 规范错误带 no-store；400、401、403、426、503 按正式契约处理，Core 通用 500 仅返回 requestId，Gateway 超 65536 字节返回 413（可为空 body）。基础设施错误不保证规范 JSON。

Swagger 使用 Sync 文档的 Try it out 调用两项实际接口。使用合成测试账号、已有合法会话 UUID、初始游标 "0" 及 afterSeq=0；后续只复制服务端签发的游标与连续序号。统一 HTTP 验证入口包含四份契约的静态资源、同步分页及授权拒绝用例，交组长统一联调。

## 调用与交接样例

以下是请求模板；替换为实际账号/UUID，不代表已有数据。

```http
PUT /v1/friends/{B.userId}
Authorization: Bearer {A.accessToken}

POST /v1/groups
Authorization: Bearer {A.accessToken}
Content-Type: application/json

{"requestId":"10000000-0000-4000-8000-000000000001","memberUserIds":["{B.userId}"]}
```

A 先加 B、C 为好友，只邀请 B 建群。此时 C 的 GET /v1/conversations?requestId={uuid} 不包含该群；C 向该群 POST 加人返回 403 AUTHORIZATION_DENIED，不写任何成员或操作回执。A 用新的 requestId 邀请 C，成功后 C 的可见快照包含 A/B/C，可见非好友的最小公开资料。消息历史、WSS 与 Sync 由相应模块实测，不能用成员接口成功代替消息权限验收。

统一真实验收：`powershell -NoProfile -File scripts/verify-social-groups-http.ps1`。需要 Docker Desktop Linux 引擎、Python 3.10+、jsonschema 及 websockets；唯一临时项目、随机端口和临时凭据，核验 CA 后通过 HTTPS 请求，结束清理自有容器/卷/网络。主代理从候选 e96d4af 的干净 Git 归档运行：5 项静态、8 项 HTTPS 全部通过，退出 0；覆盖注册/精确搜索/刷新重放/登录替换/退出、校验拒绝及好友群回归。另在独立 HTTPS 部署用 Edge 切换三份文档，并通过 Swagger Try it out 调用 GET /v1/users/me 得到 200。详情见 [PR #80](https://github.com/MilkyChocolate/PlugWorldIM/pull/80)。这不替代同步、Windows 安装版或其他模块并发事务专项验收；乙的契约静态复核已通过，未重复运行本轮 HTTPS/浏览器验收。

## English demonstration

历史模块验收索引（不与本轮 HTTP 六项相加，也不声称本轮重跑）：

| 范围 | 已交付证据 |
| --- | --- |
| 好友与唯一私聊事务 | [PR #42](https://github.com/MilkyChocolate/PlugWorldIM/pull/42)，main 完整 Java 117 项通过，含并发唯一性、事务回滚与 HTTP 边界 |
| 建群与不可变回执 | [PR #48](https://github.com/MilkyChocolate/PlugWorldIM/pull/48)，候选完整 Java 185 项，合并后专项 67 项通过 |
| 加人与成员快照 | [PR #49](https://github.com/MilkyChocolate/PlugWorldIM/pull/49)，候选完整 Java 231 项，main16a32bc 成员专项 46 项通过 |

1. Start the six services, verify the local CA fingerprint and open /docs/.
2. Select Authentication. Register and log in with disposable accounts; use session.userId and tokens.accessToken. Rotate a refresh token once, show replay rejection, and explain why an old unexpired access token still works. Select Friends, authorize A and add B and C; retry adding B and show the same DIRECT conversation.
3. Select Groups and authorize A again. Create a group with B and retain the operation request ID.
4. Repeat the request; show the original result. Change the targets under the same ID; show HTTP 409.
5. Before inviting C, use C's token to show HTTP 403 for member changes and absence from the snapshot.
6. Invite C with a new request ID, list all pages, and show A, B and C exactly once for this group.
7. Show a structural rejection with a new tracking ID and a bound rejection echoing the original ID. Explain why retries retain the original operation ID.
8. Select Sync and authorize the current member. Query user events from cursor "0" and continue with the returned nextCursor; query conversation history from afterSeq=0 with limit=1 and continue with the last sequence. Show rejection for a non-member and complete history after joining.
