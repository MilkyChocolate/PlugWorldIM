# 会话撤销持久化接线

`TransactionalSessionOutbox` 同时实现鉴权端的 `RevocationWriter` 和丁侧的 `SessionOutbox`。它在鉴权事务中保存撤销事件，`RevocationPublisher` 在独立事务中领取已提交的记录并发布。

## Core 接线

CoreApplication 已显式导入 `OutboxConfiguration`，Gateway 不导入。此配置注册一个同时可按上述两个接口注入的 Bean。默认入口的写入接线已由 CoreOutboxWiringTest 验证；NATS 连接和后台发布仍须另行装配。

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

乙可将该事务适配器和绑定实际 NATS 连接的 `RevocationPublisher.Transport` 传给发布器。Transport 的 publish 和 flush 必须使用同一连接。后台发布及 Gateway 重复消费仍需生产接线。当前配置不会自行创建 NATS 连接或启动任务。

## 周期调度接线

`RevocationPollingLifecycle` 是可显式注册为 Bean 的 SmartLifecycle。构造参数为发布器、每批结束到下次尝试的间隔、停止等待上限；两个 Duration 必须为正数。构造不启动线程，Spring refresh 后启动，关闭上下文时停止。单线程 fixed-delay 保证同一实例不重叠；失败记录脱敏错误类别并在下个周期重试，待发布数据仍由数据库保存。多实例竞争依赖已有 SKIP LOCKED。

乙在实际 Transport 可用后构造 RevocationPublisher，再注册 RevocationPollingLifecycle；不要在缺连接时注册空 Transport。参数示例为间隔 1 秒、停止上限 15 秒，生产取值由乙配置并与丁确认，当前没有修改公共 Config 或 pom。

停止时取消后续周期，等待当前批次完成。超时会中断工作线程并抛出异常，不能当作已经干净停止；传输必须遵守有界等待及中断契约。其 phase 为 Integer.MAX_VALUE；连接生命周期应使用更低 phase，使连接先启动、在发布器停止后才关闭。Spring 每阶段关闭上限应大于组件停止上限。不要从发布工作线程内调用 stop。

停止后待发布行不删除；重新创建生命周期和连接后会继续领取。隔离测试覆盖周期重试、单实例不重叠、等待当前批次、停止后不领取及组件/连接重建恢复。组件重建不等于 JVM 崩溃或容器重启验证，后者仍需部署联调。

鉴权集成测试显式导入实际配置，验证退出、替换产生的记录可由发布器领取，以及发布失败不恢复已撤销会话。该组测试捕获传输边界。真实 NATS 测试使用同一个生产事务适配器，运行方式见 [发布契约](../../docs/outbox-contract.md)。
