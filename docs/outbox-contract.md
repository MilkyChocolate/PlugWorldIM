# 会话撤销 Outbox 最小接口

已提供撤销事件模型、事务写入、单批发布逻辑和对应 Mapper。鉴权与发布通过正式 DDL 及隔离 PostgreSQL/NATS 测试；乙已将周期调度注册到生产 Core，Gateway 撤销消费已接线。丙的[六服务 #22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22) 已验证自动撤销发布、NATS 断线补发和停止/重建。该跨模块证据不计作丁独立测试；[#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12) 仍需丁核对最终验收清单、main 复核和结单记录。

跟踪任务为 [PW-06-A #12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)。`TransactionalSessionOutbox` 实现 `SessionOutbox` 和鉴权的 `RevocationWriter`。`OutboxConfiguration` 注册写入器和发布事务适配器，Core 已显式导入。乙已在生产 Transport 上注册后台周期组件 `RevocationPollingLifecycle`，详见 [Core 接线说明](../backend/java/OUTBOX.md)。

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

## 历史对接清单

以下是接口设计阶段的待确认项，不能作为当前未交付状态；实际接线与六服务结果见文首和各 Issue 的验收记录。

- 乙（#4、#7）：事务注入方式、未开启事务时的拒绝方式、两次写入失败如何触发外层回滚。
- 乙（#5）：subject、JSON 字段、重复事件与旧连接清理，通知丢失时 Core 权限复查。
- 丙（PW-02）：正式 DDL 已用于鉴权集成测试；事件清理策略及生产权限仍待对齐。
- 乙（#3）：后台发布任务的生命周期和错误暴露方式；丁不修改公共装配入口。

## 单批发布和重试

`RevocationPublisher.publishBatch()` 返回本次已提交的发布标记数。空批返回 0，不发起 flush。仅领取 `aggregate_type=session` 且 `event_type=session.revoked` 的未发布行，其他事件由各自的发布器处理。

- Core 提供 `Transactions`，在独立的短事务中用同一数据源执行整个回调，提交成功后才返回。不得在会话写入事务中直接发通知。
- `Transport` 需将 publish、flush 委托给同一 NATS 连接，保留超时、中断和连接异常。每批发完后等待一次 flush，超时 2 秒。调用方负责调度、重试间隔和连接生命周期。
- Mapper 按白名单校验 JSONB 的两个字段，要求 sessionId 与 aggregate_id 一致。非法行导致整批在发送前失败。需凭 event_id 检查并修复错误记录，否则后续轮询会再次选中它。日志不要输出 payload。
- 标记仅更新未发布的对应撤销记录，每条必须影响一行。整批回滚也会撤销 attempts 增量，因此该列不统计已回滚的失败次数。正式字段语义待 #19 确认。

## 隔离验证

使用 JDK 21+、Maven 3.9 和本机 NATS Server 可执行文件。在仓库根目录执行以下命令，把参数替换为可执行文件的绝对路径。

```powershell
mvn -B -f tests/outbox/pom.xml "-Dnats.server=C:/tools/nats-server.exe" test
```

测试工程独立解析测试依赖，直接编译发布器和 Mapper 并加载对应的 XML，不需要已有数据库或 NATS 服务。测试启动临时 PostgreSQL 16 和回环地址上的 NATS Server，退出时关闭二者。验证两笔重叠事务领取 32+1 条记录、确认丢失后的重复投递、标记失败后的整批回滚、非法载荷拦截、线程中断及连接关闭后的补发。确认丢失用真实 flush 成功后注入超时异常的方式复现。

调度测试还覆盖周期失败后补发、停止后重建连接与组件，以及独立 JVM 在发送后标记前被强制终止、随后新 JVM 从同一测试库补发。后者故意在 flush 后暂停，确保验证的是提交前崩溃窗口；重复投递属于预期。测试通过 `nats.server` 指定二进制，应使用部署版本 2.10.29 验证兼容性，不能仅沿用其他版本的结果。它仍不代表容器编排、生产 Gateway 或真实网络故障验收。

## 验证范围与收口

`OutboxAuthPostgresTest` 已使用仓库两份正式 DDL 验证退出、替换、任一事件插入失败的回滚，以及发布失败保留撤销状态和补发。此组捕获传输边界，不连接 NATS；独立 NATS 测试使用最小表和生产事务适配器，均不能单独证明部署行为。生产自动发布、NATS 断线补发和停止/重建另由丙的 #22 六服务验收覆盖。丁仍须把这些跨模块证据与自己的组件测试、main 复核分开记录，核对 #12 原验收清单后收口；未见证据的重复消费故障路径不得写成已通过。
