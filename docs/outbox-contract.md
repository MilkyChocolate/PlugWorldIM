# 会话撤销 Outbox 最小接口

状态：丁提供的对接草案，待乙确认调用与消费、丙确认表结构。用于解除 PW-03-E 与 PW-06 的循环等待，不代表持久化或发布已实现。

跟踪任务：[PW-06-A #12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)。Java 接口 `core.im.SessionOutbox` 与不可变 `Revocation` 已提供；无默认实现、无 Spring Bean 注册，不会假装写入成功。乙可据此确定注入与调用位置，正式接线前须完成 Mapper 和真实事务验证。

## 调用与事务

乙在退出或替换登录的同一个 `TransactionTemplate` 回调内更新会话状态，然后调用 `SessionOutbox.enqueueRevocation(event)`。event 包含 eventId、userId、sessionId 和 reason。reason 仅允许 LOGOUT、REPLACED、REVOKED。

丁的持久化实现必须加入调用方已有的 Spring 事务，禁止另开连接、自动提交或 REQUIRES_NEW；未处于事务时必须明确失败。MyBatis SqlSessionFactory 与事务管理器使用同一个 DataSource。成功返回仅表示两条写入均已执行，不表示外层事务已经提交或通知已送达。

同一事务内写入：

| 表 | 字段与语义 |
| --- | --- |
| outbox_events | event_id=eventId；aggregate_type=session；aggregate_id=sessionId；event_type=session.revoked；payload 为以下 JSON；published_at 初始为空 |
| user_sync_events | user_id=userId；event_type=session.revoked；payload 与 Outbox 相同 |

```json
{"sessionId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","reason":"LOGOUT"}
```

两次插入任一次失败都向调用方传播异常，使会话变更、Outbox 与用户事件全部回滚。不得捕获错误返回成功。user_sync_events 的撤销记录不自动加入 PW-07 的好友/会话/成员增量响应白名单。

eventId 在一次逻辑操作中固定；重复 eventId 的数据库行为须与丙确认，不能用无条件 ON CONFLICT DO NOTHING 掩盖内容冲突。业务重试前由乙重新核验会话状态。

## 发布与消费

发布器由 Spring 管理启动和关闭，不在对象构造时启动裸线程。以独立的短事务选取最多 32 条未发布事件，按 created_at/event_id 排序并使用 FOR UPDATE SKIP LOCKED。只处理明确支持的事件类型。

session.revoked 的 NATS subject 为 `session.revoked`，消息体仅为上述 JSON。Gateway 将其关联到本地绑定会话；如需发送 WSS 信封，由 Gateway 负责包装，不混淆内部通知和客户端帧。

flush 成功后才更新 published_at；超时必须回滚标记并保留待重试记录。flush 不是客户端已收到或持久消费的证明。提交失败、进程退出或网络故障可能造成重复投递，消费方须容忍重复撤销。

无论通知是否及时送达，Core 都必须在每次业务操作核对当前会话，不能仅依靠推送撤销权限。

## 乙、丙待确认项

- 乙（#4、#7）：事务注入方式、未开启事务时的拒绝方式、两次写入失败如何触发外层回滚。
- 乙（#5）：subject、JSON 字段、重复事件与旧连接清理，通知丢失时 Core 权限复查。
- 丙（PW-02）：上述字段、默认值、外键、唯一约束、JSONB 与 UUID 映射、索引、事件清理策略。
- 乙（#3）：后台发布任务的生命周期和错误暴露方式；丁不修改公共装配入口。

## 必须运行的验收

真实 PostgreSQL：正常提交同时保存会话状态与两条事件；分别注入两次插入失败，验证所有写入回滚；事务外调用明确失败。真实 NATS：成功发布、超时回滚、恢复重试、重复消费、并行 worker；关闭时不泄漏任务。以上均 NOT_RUN。

接口与事件模型可以先独立编译。数据库、MyBatis、NATS 未接入前不关闭本任务，也不以替身测试宣称持久化通过。
