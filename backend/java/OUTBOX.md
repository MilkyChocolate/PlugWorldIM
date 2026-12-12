# 会话撤销持久化接线

`TransactionalSessionOutbox` 同时实现鉴权端的 `RevocationWriter` 和丁侧的 `SessionOutbox`。只实现事务写入，尚不包含 NATS 发布器。

## Core 接线

由乙在 Core 的配置中显式导入 `OutboxConfiguration`，不要在 Gateway 导入。此配置注册一个同时可按上述两个接口注入的 Bean。当前 Main/CoreApplication 未自动导入它；集成测试通过显式导入验证，部署前仍须乙完成入口接线。

依赖 Core 已有的 `SqlSessionTemplate`、`DataSourceTransactionManager` 和 `core.persistence` Mapper 扫描。XML 位于 `src/main/resources/mappers/core/OutboxMapper.xml`，使用现有 UUID TypeHandler。构造时验证 MyBatis 与事务管理器引用同一 DataSource。

鉴权服务应在会话变更的已有 `TransactionTemplate` 回调中调用：

```java
revocationWriter.enqueue(eventId, userId, sessionId, "LOGOUT");
```

reason 为 LOGOUT、REPLACED 或 REVOKED。实现用 PROPAGATION_MANDATORY 加入事务，事务外调用直接失败。Outbox 与用户事件插入必须各影响一行；异常传播并将当前事务标记为 rollback-only，即使调用者捕获写入异常也不能提交部分状态。接口返回不表示外层事务已提交，更不代表通知已投递。

正式 Schema 由丙交付：outbox_events 需要 event_id/aggregate_type/aggregate_id/event_type/payload；user_sync_events 需要 user_id/event_type/payload 及数据库生成的 cursor_id。JSONB 通过参数绑定的 jsonb_build_object 生成，仅含 sessionId/reason。列的默认值、约束、索引和迁移按 #19 确认，测试内的最小表不能当作部署迁移。

## 验证

要求 Java 21+、Maven 3.9 和可运行测试 PostgreSQL 二进制的环境。依赖从 Maven 获取；测试以随机端口创建临时数据库，退出时停止并清理。

```powershell
mvn -B -f backend/java/pom.xml '-Dtest=OutboxPostgresTest,OutboxAuthPostgresTest,DingComponentsTest' test
mvn -B -f backend/java/pom.xml verify
```

也可运行 `powershell -NoProfile -File scripts/verify-outbox.ps1`；Maven 不在 PATH 时通过 `-MavenCommand` 指定可执行文件，缓存路径可通过 `-MavenRepository` 指定。脚本验证报告必须存在、测试数大于零且没有失败或跳过。

前者验证 Mapper/事务、真实 AuthService 的替换登录与退出，以及独立组件。覆盖事务外拒绝、两个写入点失败、外层失败、捕获写入异常后仍回滚、错误数据源拒绝。后者还回归乙的配置、鉴权、HTTP/WebSocket 和 Mapper 测试。

测试失败或依赖不足必须非零退出。没有 NATS、Docker、正式迁移或 TLS 端到端验收，不以本测试结果关闭 #12。发布器后续需按已确认生命周期接入 NATS；本实现不把 published_at 标记为已发布。
