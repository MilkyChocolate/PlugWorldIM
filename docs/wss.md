# 消息 WSS 接口与接线约定

状态：消息事务、提交后 ACK、Core 定时发布及 Gateway 消息推送已通过隔离 PostgreSQL/NATS 和本地 WebSocket 验证。

[#61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61) 已合入 main `31b2bd6`，后续增量同步由 #85 合入 main `8d70c3a`。#13 与 #15 均已关闭。

甲的 [#86](https://github.com/MilkyChocolate/PlugWorldIM/issues/86) 记录真实 Windows NSIS 安装版经 Caddy HTTPS/WSS 收发、断线补齐与重启，[#87](https://github.com/MilkyChocolate/PlugWorldIM/issues/87) 记录安装版发送侧丢 ACK 后沿用原 requestId 重试。

甲随后在 main `4348f3c` 完成正式安装版 AT-01 至 AT-06 验收。以上属于甲侧联验，不计作丁独立测试。

入口为 `wss://localhost:8443/v1/ws`。先完成 TLS/WebSocket 握手，再通过 auth.bind/auth.ack 绑定会话。

令牌仅放在 auth.bind 的 payload 中，不放进 URL。Gateway/鉴权由乙负责。

## 发送请求

```json
{
  "protocolVersion": "1.0",
  "type": "message.send",
  "requestId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  "payload": {
    "conversationId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
    "content": { "kind": "TEXT", "text": "你好" }
  }
}
```

各层字段必须完整且不得增加字段。ID 使用完整 UUID 字符串。

文本长度为1–4096个 Unicode 码点，不以 UTF-16 长度计数；保留空白与换行，不自动 trim。

发送者从已认证会话取得，请求不能提供 senderId。

JSON 解码后调用 `Messages.validate`，得到 requestId、conversationId 和 text，再由 `MessageService.send` 使用已绑定会话的访问令牌提交事务。

`Messages.validate` 只验证请求，不能证明会话有效、成员有权限或数据已持久化。

`Messages.InvalidMessage` 对应 VALIDATION_FAILED，错误信息不包含消息正文。

JSON 语法、重复键、帧大小限制由入口负责；不得捕获所有异常并伪装成参数错误。

乙的 [#63](https://github.com/MilkyChocolate/PlugWorldIM/pull/63) 已完成实际 WebSocket 严格解析、重复字段拒绝、尾随内容拒绝及错误映射。Gateway 已配置65536的文本消息大小限制。

入口限制实现与真实严格解析测试已有对应证据，但不将 HTTP 请求大小专项直接等同为 WebSocket 精确字节边界专项测试。

## 事务、重试与投递

消息、会话序号更新和 Outbox 事件必须共用 Spring 事务和数据源；SQL 通过 MyBatis Mapper/XML 执行。

会话及成员资格必须在事务内核对，锁顺序需要与群操作和会话替换保持一致。

事务提交成功之后，入口才可发送 message.ack，payload 包含 status=committed、conversationId、messageId、seq（正整数）和 createdAt。

回滚不得发送成功 ACK。返回 ACK 对象本身不等于事务已经提交。

同一会话和 requestId 重试时核对发送者及文本，返回首次 messageId、seq 和 createdAt，不再创建消息或 Outbox 事件。

内容或发送者冲突返回 MESSAGE_REQUEST_CONFLICT。非成员返回 AUTHORIZATION_DENIED。丢失 ACK 时客户端必须复用原 requestId。

Outbox 发布 message.created，payload 包含 conversationId、messageId、senderId、seq、createdAt、content。

发布确认后才标记数据库记录；发布成功但数据库提交失败可能导致重投。客户端按消息标识去重，断线后通过同步补齐。不得宣称恰好一次投递。

Core 使用同一数据源的 `SpringMessageTransactions` 和 `MessagePublisher`，由 `MessagePollingLifecycle` 周期调用 `publishBatch()`。

它与撤销发布器共用当前配置中的轮询与停止时限。

Transport 的 publish 和 flush 使用同一 NATS 连接；若发布期间连接重建，本批事务回滚，不能用新连接的 flush 确认旧连接发送。

Gateway 消费 `message.created` 后校验事件、按当前会话与成员权限向已绑定客户端发帧，并容忍重复投递。

## 验证边界

正式 PostgreSQL 迁移下的隔离测试已覆盖：

- 同请求并发重试。
- 不同请求并发序号。
- 非成员及撤销会话拒绝。
- 消息或事件写入失败后的事务回滚。
- 消息事件发布成功后标记。
- flush 失败保留待发布状态。
- 无效载荷拒发。

默认 Core/Gateway 测试已通过实际 WebSocket 帧验证提交后 ACK 和重试返回相同结果。

隔离 NATS Server 测试还验证了定时发布到双方客户端、发送已到达但数据库标记丢失后的重复投递，以及 broker 中断时保留待发布事件、恢复后补发。

### 丁侧验证

#61 阶段完整 Java verify 254/254通过。

最终候选 `b3edeef` 定向验证16/16通过，退出码0。包括 MessagePostgresTest、NatsMessagePublisherIT 与 NatsRevocationIT。

main `8d70c3a` 的 Java CI 26套279/279通过，Bootstrap 通过。

远端 CI 与丁侧本机测试分开记录。

### 联合验收

- [#75](https://github.com/MilkyChocolate/PlugWorldIM/issues/75)：同请求重试、消息去重及 NATS 恢复。
- [#77](https://github.com/MilkyChocolate/PlugWorldIM/issues/77)：群成员授权、非成员拒绝及消息顺序。
- [#84](https://github.com/MilkyChocolate/PlugWorldIM/issues/84)：完全丢 ACK 后跨连接历史归并、断线补齐与分页恢复。
- [#87](https://github.com/MilkyChocolate/PlugWorldIM/issues/87)：安装版发送侧首次成功 ACK 丢失，使用原 requestId Retry，两次回执一致，消息及关联事件无重复。
- [#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22)：六服务自动发布、NATS 断线恢复及停止/重建。
- [#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518)：main `4348f3c` 正式安装版 AT-01 至 AT-06 全部通过。

正式 AT-04 中，首次消息已提交但成功 ACK 被截留，安装版保留原请求重试。两次 ACK 的消息 ID、序号及时间戳一致，消息、已发布关联事件、界面气泡及对端历史均为1条。

正式 AT-05 中，Outbox 写入故障实际触发，连接关闭1011，未发送成功 ACK，消息、事件及 next_seq 保持原值，故障注入对象已清理。

正式 AT-06 中，离线新增三条消息按连续序号补齐，两轮重连未产生重复。

### 剩余边界

成员退出与发送的并发竞态、broker 恢复瞬间 Gateway 推送是否丢帧仍未取得本页对应的独立专项证据，标为 NOT_RUN。

断线期间错过实时推送的客户端须通过增量同步补齐。

#13 与 #15 已按本期范围结项。各项验证以其实际提交、环境及制品为准，不将一个版本的测试结果直接扩展到其他版本。