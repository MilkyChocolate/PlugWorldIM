# 好友、私聊与群 HTTP 用法

默认入口 `https://localhost:8443`；使用当前部署的 Caddy CA 验证 TLS，见[部署说明](../deploy/README.md)。[Swagger UI](swagger/README.md) 位于 `/docs/`，可切换[好友契约](../contracts/http/friends.openapi.json)和[群/成员契约](../contracts/http/groups.openapi.json)。选择当前 HTTPS 同源服务器，临时测试端口无需改契约。

先经 `POST /v1/auth/register` 注册三个测试账号 A、B、C；字段为 username、password、displayName。经 `POST /v1/auth/login` 登录，字段为 username、password、clientType=`DESKTOP`、deviceId、protocolVersion=`1`、clientVersion。保存响应 tokens.accessToken 和 user.userId；同账号同客户端类型重新登录会替换旧会话。业务请求用 `Authorization: Bearer <accessToken>`，不得把凭据放入 URL、示例文件或日志。鉴权入口由乙维护，这些提示不替代正式鉴权契约。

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

成员分页每页重新鉴权；游标只定位，不授予权限。边界必须当前可见且活跃，否则 400，重新从头扫描。每页是当前提交视图，不是跨页冻结快照；游标前的并发写入需要后续完整刷新，不能丢弃扫描中的失效通知，也不能把终页视为未来写入已同步。旧事件排队后失权的显式信号与安全推进同步 cursor 仍由 [#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) 跟踪，本文件不编造该信号。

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

统一真实验收：`powershell -NoProfile -File scripts/verify-social-groups-http.ps1`。需要 Docker Desktop Linux 引擎、Python 3.10+、jsonschema 及 websockets；唯一临时项目、随机端口和临时凭据，核验 CA 后通过 HTTPS 请求，结束清理自有容器/卷/网络。初始交付时本入口及浏览器切换尚未运行（NOT_RUN），实际候选与结果见 [#26](https://github.com/MilkyChocolate/PlugWorldIM/issues/26)。并发事务与回滚的模块测试由 #23/#24/#25 的实际提交/证据追踪，本入口不冒充它们的重跑。

## English demonstration

历史模块验收索引（不与本轮 HTTP 六项相加，也不声称本轮重跑）：

| 范围 | 已交付证据 |
| --- | --- |
| 好友与唯一私聊事务 | [PR #42](https://github.com/MilkyChocolate/PlugWorldIM/pull/42)，main 完整 Java 117 项通过，含并发唯一性、事务回滚与 HTTP 边界 |
| 建群与不可变回执 | [PR #48](https://github.com/MilkyChocolate/PlugWorldIM/pull/48)，候选完整 Java 185 项，合并后专项 67 项通过 |
| 加人与成员快照 | [PR #49](https://github.com/MilkyChocolate/PlugWorldIM/pull/49)，候选完整 Java 231 项，main16a32bc 成员专项 46 项通过 |

1. Start the six services, verify the local CA fingerprint and open /docs/.
2. Select Friends. Authorize A and add B and C; retry adding B and show the same DIRECT conversation.
3. Select Groups and authorize A again. Create a group with B and retain the operation request ID.
4. Repeat the request; show the original result. Change the targets under the same ID; show HTTP 409.
5. Before inviting C, use C's token to show HTTP 403 for member changes and absence from the snapshot.
6. Invite C with a new request ID, list all pages, and show A, B and C exactly once for this group.
7. Show a structural rejection with a new tracking ID and a bound rejection echoing the original ID. Explain why retries retain the original operation ID.
