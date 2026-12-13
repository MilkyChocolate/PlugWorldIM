# 会话撤销持久化接线

`TransactionalSessionOutbox` 同时实现鉴权端的 `RevocationWriter` 和丁侧的 `SessionOutbox`。它在鉴权事务中保存撤销事件，`RevocationPublisher` 在独立事务中领取已提交的记录并发布。

## Core 接线

由乙在 Core 的配置中显式导入 `OutboxConfiguration`，不要在 Gateway 导入。此配置注册一个同时可按上述两个接口注入的 Bean。当前 Main/CoreApplication 未自动导入它；集成测试通过显式导入验证，部署前仍须乙完成入口接线。

依赖 Core 已有的 `SqlSessionTemplate`、`DataSourceTransactionManager` 和 `core.persistence` Mapper 扫描。XML 位于 `src/main/resources/mappers/core/OutboxMapper.xml`，使用现有 UUID TypeHandler。构造时验证 MyBatis 与事务管理器引用同一 DataSource。

鉴权服务应在会话变更的已有 `TransactionTemplate` 回调中调用：

```java
revocationWriter.enqueue(eventId, userId, sessionId, "LOGOUT");
```

reason 为 LOGOUT、REPLACED 或 REVOKED。实现用 PROPAGATION_MANDATORY 加入事务，事务外调用直接失败。Outbox 与用户事件插入必须各影响一行；异常传播并将当前事务标记为 rollback-only，即使调用者捕获写入异常也不能提交部分状态。接口返回不表示外层事务已提交，更不代表通知已投递。

正式 Schema 使用仓库的 `contracts/database/migrations/0001_im.up.sql` 和 `0002_group_operations.up.sql`。outbox_events 写入 event_id/aggregate_type/aggregate_id/event_type/payload；user_sync_events 写入 user_id/event_type/payload，由数据库生成 cursor_id。JSONB 通过参数绑定的 jsonb_build_object 生成，仅含 sessionId/reason。

## 验证

要求 Java 21+、Maven 3.9 和可运行测试 PostgreSQL 二进制的环境。依赖从 Maven 获取；测试以随机端口创建临时数据库，退出时停止并清理。

```powershell
mvn -B -f backend/java/pom.xml '-Dtest=OutboxPostgresTest,OutboxAuthPostgresTest,DingComponentsTest' test
mvn -B -f backend/java/pom.xml verify
```

也可运行 `powershell -NoProfile -File scripts/verify-outbox.ps1`；Maven 不在 PATH 时通过 `-MavenCommand` 指定可执行文件，缓存路径可通过 `-MavenRepository` 指定。脚本验证报告必须存在、测试数大于零且没有失败或跳过。

前者验证 Mapper/事务、真实 AuthService 的替换登录与退出，以及独立组件。覆盖事务外拒绝、两个写入点失败、外层失败、捕获写入异常后仍回滚、错误数据源拒绝。后者还回归乙的配置、鉴权、HTTP/WebSocket 和 Mapper 测试。

`OutboxAuthPostgresTest` 从当前检出的仓库读取上述两份正式 DDL，在临时 PostgreSQL 中执行，验证真实鉴权与撤销写入、发布标记的兼容性。运行目录须在仓库内；缺少脚本直接失败。它不运行迁移执行器或迁移台账，不代表部署迁移验收。`OutboxPostgresTest` 和 `tests/outbox` 仍使用最小表验证事务及故障边界。

测试失败或依赖不足必须非零退出。真实 NATS 隔离测试由 `tests/outbox` 提供。迁移执行器、生产权限、后台生命周期、Gateway 消费、Docker 和 TLS 端到端仍待验收。写入器不更新 published_at，发布器仅在 flush 成功后更新。

## 发布事务与传输接线

`OutboxConfiguration` 同时注册 `SpringRevocationTransactions`。该适配器验证 Mapper 与事务管理器引用同一 DataSource，使用 REQUIRES_NEW 和 10 秒事务超时。它将领取、发送、flush 和发布标记放在同一个短事务中，提交成功后才返回数量。发布应由后台调度调用，不能在鉴权事务回调内触发。

乙完成 Core 的显式导入后，可将该事务适配器和绑定实际 NATS 连接的 `RevocationPublisher.Transport` 传给发布器。Transport 的 publish 和 flush 必须使用同一连接。周期调度、失败重试、关闭等待及 Gateway 重复消费仍需生产接线。当前配置不会自行创建 NATS 连接或启动任务。

鉴权集成测试显式导入实际配置，验证退出、替换产生的记录可由发布器领取，以及发布失败不恢复已撤销会话。该组测试捕获传输边界。真实 NATS 测试使用同一个生产事务适配器，运行方式见 [发布契约](../../docs/outbox-contract.md)。
