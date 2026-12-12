# Java 服务基础

本模块使用 Java 21、Spring Boot 3.5.16、MyBatis Starter 3.0.5。一个可执行 JAR 提供 `gateway`、`core` 两种角色，采用标准 Maven 源码、测试和资源目录。

当前实现为服务装配基础：配置校验、HTTP 进程启动、角色隔离、Mapper XML 加载与 Core 事务配置。登录、WSS 绑定、刷新、退出及业务事件发布仍在后续任务中；不能用服务启动成功代替业务验收。

## 构建与测试

在项目根目录使用 JDK 21、Maven 3.9.15：

```powershell
mvn -B -f backend/java/pom.xml clean verify
```

自动化测试覆盖配置与错误信息、角色选择、真实 Spring 上下文中的 Mapper 隔离、同一数据源装配，以及真实 HTTP 端口上的数据库不可用响应。它们不证明 PostgreSQL SQL 执行、数据库权限或事务回滚已经通过。

## 运行

按 `config.example.json` 创建实际配置（放在被忽略的 `private/` 目录），分别给 Gateway/Core 设置数据库账号。将数据库密码和至少 32 字节的签名材料写入独立凭据文件；相对凭据路径按配置文件所在目录解析。示例不包含可用凭据。

```powershell
$env:PWIM_CONFIG_FILE = (Resolve-Path 'private/core/config.json').Path
$env:PWIM_LISTEN_PORT = '8080'
java -jar backend/java/target/plugworldim-server-0.1.0-SNAPSHOT.jar core
```

另一个终端使用 Gateway 配置、不同端口和 `gateway` 参数。缺少配置、未知角色、多个角色、无效端口及不合法 JSON 将明确失败。不能把实际配置提交到 Git。

`GET /__infra/health` 检查当前角色的数据库连接，连接有效返回 200/`UP`，不可用返回 503/`DOWN`。该接口不表示 NATS、数据库表结构、鉴权和消息功能已就绪。宿主机上的这些端口只用于开发；最终对外入口由 Caddy 提供 HTTPS/WSS。

Docker 构建上下文为 `backend/java`，镜像使用 Java 21，默认以非 root 用户运行：

```powershell
docker build -t plugworldim-java:dev backend/java
```

Compose、数据库迁移和凭据挂载由 PW-02 提供。容器构建与真实 PostgreSQL 集成尚待环境到位后验证。

## 后续接入约定

- Core 接口放在 `core.persistence`，XML 放在 `src/main/resources/mappers/core/`；Gateway 接口放在 `gateway.persistence`，XML 放在 `mappers/gateway/`。
- 使用显式构造器结果映射和绑定参数。UUID 经共享 TypeHandler 处理；不启用二级缓存，本地缓存范围为 `STATEMENT`。
- Core 的 Mapper 和 `TransactionTemplate` 共用同一个 `DataSource`。业务组件通过 Spring 构造器注入；后续后台任务由 Spring 管理生命周期。
- Gateway 只装配会话查询 Mapper；真正的禁止写入必须由 PostgreSQL 账号权限落实，不能仅凭 Java 接口声明。
- 现有最小查询为用户资料、会话槽和会话撤销原因。实际表结构、JSONB/UUID/时间映射及权限仍需真实 PostgreSQL 验证。

任务与交接见 [Java 工作记录](../../docs/java-work.md)。
