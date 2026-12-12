# 消息 WSS 接口与接线约定

状态：请求校验已实现；以下事务、ACK 和推送行为为接线要求，尚未完成集成验证。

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

JSON 解码后调用 `Messages.validate`，得到 requestId、conversationId 和 text。该方法只验证请求，不能证明会话有效、成员有权限或数据已持久化。`Messages.InvalidMessage` 对应 VALIDATION_FAILED，错误信息不包含消息正文。JSON 语法、重复键、帧大小限制由入口负责；不得捕获所有异常并伪装成参数错误。

## 事务、重试与投递

消息、会话序号更新和 Outbox 事件必须共用 Spring 事务和数据源；SQL 通过 MyBatis Mapper/XML 执行。会话及成员资格必须在事务内核对，锁顺序需要与群操作和会话替换保持一致。

事务提交成功之后，入口才可发送 message.ack，payload 包含 status=committed、conversationId、messageId、seq（正整数）和 createdAt。回滚不得发送成功 ACK。返回 ACK 对象本身不等于事务已经提交。

同一会话和 requestId 重试时核对发送者及文本，返回首次 messageId、seq 和 createdAt，不再创建消息或 Outbox 事件。内容或发送者冲突返回 MESSAGE_REQUEST_CONFLICT。非成员返回 AUTHORIZATION_DENIED。丢失 ACK 时客户端必须复用原 requestId。

Outbox 发布 message.created，payload 包含 conversationId、messageId、senderId、seq、createdAt、content。发布确认后才标记数据库记录；发布成功但数据库提交失败可能导致重投。客户端按消息标识去重，断线后通过同步补齐。不得宣称恰好一次投递。

## 待集成验证

并发重试、成员退出、事务回滚、提交后丢 ACK、NATS 失败恢复、Gateway 实际发帧均 NOT_RUN。当前纯 JDK 测试仅证明输入校验，不替代数据库或端到端验收。
