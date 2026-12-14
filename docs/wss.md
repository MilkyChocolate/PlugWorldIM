# 消息 WSS 接口与接线约定

状态：请求校验、消息事务核心与 `message.created` 单批发布组件已实现。默认 Core/Gateway 的本地 WebSocket 发送、提交后 ACK 和同请求重试已在正式数据库迁移下验证；生产发布调度、NATS 消费及 Caddy WSS 尚待联调。

入口为 `wss://localhost:8443/v1/ws`。先完成 TLS/WebSocket 握手，再通过 auth.bind/auth.ack 绑定会话。令牌仅放在 auth.bind 的 payload 中，不放进 URL。Gateway/鉴权由乙负责。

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

各层字段必须完整且不得增加字段。ID 使用完整 UUID 字符串。文本长度为 1–4096 个 Unicode 码点，不以 UTF-16 长度计数；保留空白与换行，不自动 trim。发送者从已认证会话取得，请求不能提供 senderId。

JSON 解码后调用 `Messages.validate`，得到 requestId、conversationId 和 text，再由 `MessageService.send` 使用已绑定会话的访问令牌提交事务。`Messages.validate` 只验证请求，不能证明会话有效、成员有权限或数据已持久化。`Messages.InvalidMessage` 对应 VALIDATION_FAILED，错误信息不包含消息正文。JSON 语法、重复键、帧大小限制由入口负责；不得捕获所有异常并伪装成参数错误。

## 事务、重试与投递

消息、会话序号更新和 Outbox 事件必须共用 Spring 事务和数据源；SQL 通过 MyBatis Mapper/XML 执行。会话及成员资格必须在事务内核对，锁顺序需要与群操作和会话替换保持一致。

事务提交成功之后，入口才可发送 message.ack，payload 包含 status=committed、conversationId、messageId、seq（正整数）和 createdAt。回滚不得发送成功 ACK。返回 ACK 对象本身不等于事务已经提交。

同一会话和 requestId 重试时核对发送者及文本，返回首次 messageId、seq 和 createdAt，不再创建消息或 Outbox 事件。内容或发送者冲突返回 MESSAGE_REQUEST_CONFLICT。非成员返回 AUTHORIZATION_DENIED。丢失 ACK 时客户端必须复用原 requestId。

Outbox 发布 message.created，payload 包含 conversationId、messageId、senderId、seq、createdAt、content。发布确认后才标记数据库记录；发布成功但数据库提交失败可能导致重投。客户端按消息标识去重，断线后通过同步补齐。不得宣称恰好一次投递。

Core 装配时使用同一数据源的 `SpringMessageTransactions` 和 `MessagePublisher`，由生产调度周期调用 `publishBatch()`。Transport 的 publish 和 flush 必须使用同一 NATS 连接；若发布期间连接重建，不得用新连接的 flush 确认旧连接发送。Gateway 消费 `message.created` 后负责校验事件、按会话授权向已绑定客户端发帧和处理重复投递。以上装配与真实网络行为仍待联调。

## 验证边界

正式 PostgreSQL 迁移下的隔离测试已覆盖同请求并发重试、不同请求并发序号、非成员及撤销会话拒绝、消息或事件写入失败后的事务回滚，以及消息事件发布成功后标记、flush 失败保留待发布状态和无效载荷拒发。默认 Core/Gateway 测试已通过实际 WebSocket 帧验证提交后 ACK 和重试返回相同结果；服务方法返回时事务已经提交。

成员退出与发送的并发竞态、提交后丢 ACK、真实 NATS 故障恢复、生产定时调度、Gateway 消息推送、Caddy TLS/WSS 及桌面客户端操作均 NOT_RUN；本地集成测试不替代部署端到端验收。
