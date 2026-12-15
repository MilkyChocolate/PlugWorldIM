# Java 服务基础

本模块使用 Java 21、Spring Boot 3.5.16、MyBatis Starter 3.0.5。一个可执行 JAR 提供 `gateway`、`core` 两种角色，采用标准 Maven 源码、测试和资源目录。

当前实现包含角色装配、注册、登录、本人资料、用户名搜索、刷新凭据轮换和会话校验。Core 默认装配好友及群组服务，Gateway 转发好友列表、加好友、建群、加群成员和会话成员分页请求。Gateway 另提供鉴权 HTTP 转发、WebSocket 身份绑定、心跳、NATS 撤销通知及数据库轮询检查。Core 处理消息事务和周期发布，Gateway 转发用户事件和会话历史的增量同步请求。

群组接口包括 `POST /v1/groups`、`POST /v1/groups/{conversationId}/members` 和 `GET /v1/conversations`。Gateway 转发 Bearer、JSON 和原始查询参数，Core 校验会话和成员资格，并按请求编号处理写入重试。字段及分页游标见 [群组 HTTP 契约](../../contracts/http/groups.openapi.json)。

退出与替换登录在同一事务写入撤销事件。Core 入口显式导入 `OutboxConfiguration`，通过 `RevocationWriter` 使用生产 `TransactionalSessionOutbox`。Gateway 不加载写入器。任一事件写入失败都会回滚会话变更。部署前须执行正式数据库迁移。

默认双角色各自连接 `natsUrl`，首次连接失败会终止启动，运行中断线后自动重连。Core 在非 `db-only` 模式下启动 `RevocationPollingLifecycle`，用已有 `RevocationPublisher` 周期调用 `publishBatch()`。发布失败或批次中途重连会回滚发布标记，后续自动重试。flush 仅确认与 NATS 服务端的往返，无法保证订阅者已处理。每个 Gateway 独立订阅 `session.revoked`，按 sessionId 通知并关闭匹配连接，同时保留逐帧核验和每秒数据库复核。

两个可选配置项均以正整数毫秒计。Core 每批结束后等待 `revocationPollMillis`（默认 1000）再尝试。关闭时先停止领取，等待当前批次最多 `revocationStopTimeoutMillis`（默认 15000），再由 Spring 销毁连接。超时会中断工作线程并报告停止异常，未标记的事件可在下次启动重试。停止等待上限必须短于 `spring.lifecycle.timeout-per-shutdown-phase`，部署时还需给容器留出足够的优雅停机时间。

## 消息发送入口

Gateway 只接受已绑定连接的 `message.send`。按原始 UTF-8 字节限制帧大小，核验当前会话和请求后，通过内部 `POST /internal/messages/send` 携带绑定时的 Bearer 访问 Core。该地址不属于 Gateway 公共 HTTP 路由。Core 再次鉴权和校验请求。

Core 通过 OutboxConfiguration 注入 `MessageHttp.Sender`。服务必须在事务内重新核验身份和成员资格，提交后返回首次保存的回执。Gateway 核对请求号、会话、消息标识、序号和时间，才返回 `committed`。已知参数、权限和冲突错误返回 `rejected`。缺少服务、提交结果未知或回执不匹配时关闭连接，不发送成功或确定失败回执，重试应沿用原请求号。

发送回执和接收方 `message.created` 推送是两条独立链路。详见[消息约定](../../docs/wss.md)。

每个 Gateway 用单独的 NATS 订阅处理 `message.created`。对每个已绑定连接，Gateway 携带该连接的访问凭据请求 Core 内部 `POST /internal/messages/delivery`。Core 核对会话、当前成员资格和已提交消息、事件的一致性，返回消息 ID 与入库时间。Gateway 在发帧前再次核验绑定，时间按 UTC 输出。该接口不对外转发，Gateway 无需新增数据库权限。

同一连接仅记住最近 256 个成功投递的消息 ID。连接中断、授权服务不可用或 NATS 中断时可能漏收，客户端仍需去重并通过同步补齐。当前按连接逐个请求授权，适用于课程演示规模。NatsMessageIT 使用隔离库写入已提交的测试事件和真实代理验证接收链路，NatsMessagePublisherIT 使用默认双角色验证周期发布、已绑定客户端接收和 NATS 中断恢复，并单测发布标记丢失时的重投。两个发布任务共用 NATS 连接，分别执行。

## 增量同步入口

Gateway 转发 `POST /v1/sync/user` 和 `POST /v1/sync/conversation`。Core 要求单一 Bearer 凭据和 UTF-8 JSON。请求上限为 65536 字节，拒绝查询参数、重复键及尾随内容。数值在转成整数前按精确值验证。Core 在解析请求和验证身份后检查版本、结构和用户游标。

Core 可单独配置 `syncCursorKeyFile`，路径相对配置文件目录，内容为与 JWT 签名密钥不同的至少 32 字节密钥。未配置时按固定用途标签 `plugworldim:sync-cursor-key:v1` 从现有签名密钥派生 HMAC-SHA256 子密钥，无需修改现有部署。各 Core 实例须使用一致的游标签名配置。变更有效密钥会使已有游标失效。

Core 通过 `SyncHttp.Queries` 注入查询实现。用户查询接收已验签的位置，在事务内复核当前会话、用户锁与游标存在性。会话查询还须复核成员资格和序号连续性。sync 1.0 允许当前有效成员读取完整群历史，包括入群前的消息。无权访问会话返回 403，身份失效返回 401。

Gateway 对重复身份头和超长请求分别返回 400 和 413，响应体可为空。Core 对无效游标返回 400，对不支持的协议版本返回 426。缺少查询组件时有效请求返回 503，内部查询异常返回 500 且响应体只含 `requestId`。错误响应不携带成功页或新游标。客户端应保留上次成功提交的进度，不能从临时错误或 403 推断永久失权。详见[同步约定](../../docs/sync.md)。

## 构建与测试

### Java 完整验证入口

从仓库根目录运行下列命令。示例要求 JDK 21、Maven、Python 3、PostgreSQL 16 的 psql 和 NATS Server 2.10.29 可用，具体路径设置见下文。可用 `-Maven` 与 `-NatsServer` 指定可执行文件路径。

```powershell
powershell -NoProfile -File backend/java/verify-java.ps1
```

脚本先运行全部 `*Test`、NatsRevocationIT、NatsMessageIT 和 NatsMessagePublisherIT，再使用刚构建的 JAR 做 PackagedRolesIT。任一步失败、测试跳过、关键报告缺失或 JAR 摘要变化均返回失败。成功后可收集 `backend/java/target/java-verification.json`，其中仅有制品名、SHA-256 和测试计数。Surefire 原始报告可能带有本机属性，保留在本地诊断。此命令不验证 Docker、Caddy 或桌面安装版。

同步验收须同时检查三份报告。`SyncEntryTest` 验证默认双角色、签名分页和 HTTP 错误，`SyncPostgresTest` 验证真实查询、成员权限和并发可见性，`core.im.SyncPagesTest` 验证分页结果。脚本按完整包名核对报告，不能只看总测试数。

### 分步执行

在项目根目录使用 JDK 21、Maven 3.9.15。正式角色测试还需要 Python 3 和 PostgreSQL 16 的 psql。若两者不在 PATH，设置 `PWIM_SOCIAL_PYTHON` 和 `PWIM_SOCIAL_PSQL` 指向对应可执行文件，群组测试另设 `PWIM_GROUP_PYTHON` 和 `PWIM_GROUP_PSQL`。

```powershell
mvn -B -f backend/java/pom.xml clean verify
```

自动化测试会自动启动隔离的 PostgreSQL 16.16，验证生产 Mapper、UUID/时间/JSONB 映射、并发会话、刷新轮换、回滚和最小读取权限，并运行实际 HTTP/WebSocket 请求。测试库由测试创建及关闭，不连接开发者现有数据库。第一次运行需要下载当前平台的数据库二进制；Linux 运行用户不能为 root，Docker 构建阶段已采用普通用户。

普通测试使用 `db-only` Spring profile 隔离本机 NATS。要同时执行真实 NATS 联测，指定 nats-server 2.10.29 可执行文件路径并显式包含 NatsRevocationIT、NatsMessageIT 和 NatsMessagePublisherIT。

```powershell
mvn -B -f backend/java/pom.xml "-Dnats.server=$((Get-Command nats-server).Source)" "-Dtest=*Test,NatsRevocationIT,NatsMessageIT,NatsMessagePublisherIT" clean verify
```

该专项启用默认装配和正式 DDL，在回环地址启动独立 NATS。暂停 Gateway 数据库定时复核后验证自动撤销通知，另测断线保留及自动补发、关闭顺序和手动单批发布。HTTP/WebSocket 测试走本机明文端口，Caddy HTTPS/WSS 需单独验证。

### 验证打包后的双角色

上一步构建成功后，用同一个可执行 JAR 启动两个独立的 Java 进程。测试使用临时 PostgreSQL 和 NATS，执行正式角色初始化、迁移和授权，检查 Mapper 资源、两端健康状态、经 Gateway 注册和登录、好友与群组操作、WebSocket 绑定及退出撤销。测试结束后清理进程。使用绝对路径也可以验证其他构建目录中的制品。

```powershell
$jar = (Resolve-Path 'backend/java/target/plugworldim-server-0.1.0-SNAPSHOT.jar').Path
mvn -B -f backend/java/pom.xml "-Dnats.server=$((Get-Command nats-server).Source)" "-Dpwim.jar=$jar" "-Dtest=PackagedRolesIT" test
```

## 运行

按 `config.example.json` 创建实际配置（放在被忽略的 `private/` 目录），分别给 Gateway/Core 设置数据库账号。将数据库密码和至少 32 字节的签名材料写入独立凭据文件；相对凭据路径按配置文件所在目录解析。示例不包含可用凭据。

```powershell
$env:PWIM_CONFIG_FILE = (Resolve-Path 'private/core/config.json').Path
$env:PWIM_LISTEN_PORT = '8080'
java -jar backend/java/target/plugworldim-server-0.1.0-SNAPSHOT.jar core
```

另一个终端使用 Gateway 配置、不同端口和 `gateway` 参数。缺少配置、未知角色、多个角色、无效端口及不合法 JSON 将明确失败。不能把实际配置提交到 Git。

`GET /__infra/health` 检查当前角色的数据库连接，连接有效返回 200/`UP`，不可用返回 503/`DOWN`。该接口不表示 NATS、数据库表结构、鉴权和消息功能已就绪。宿主机上的这些端口只用于开发；最终对外入口由 Caddy 提供 HTTPS/WSS。

### Docker 构建

构建上下文为 `backend/java`，镜像使用 Java 21，默认以非 root 用户运行。构建阶段只运行可独立执行的配置、双角色、鉴权、健康检查、Outbox 数据库及消息组件测试。`.dockerignore` 仅允许 Maven 配置、Java 代码、Mapper XML 和测试配置进入构建上下文。完整测试还依赖仓库根目录的 `contracts/database` 和 `contracts/http`，发布镜像前应在同一提交上单独执行上面的完整验证。

```powershell
docker build -t plugworldim-java:dev backend/java
```

Compose、数据库迁移和凭据挂载由 PW-02 提供。容器网络、挂载权限和 Caddy HTTPS/WSS 通过下面的部署验收单独验证。

### 检查本地 HTTPS/WSS 部署

按 [部署步骤](../../deploy/README.md) 启动独立测试项目，等待迁移成功、双角色启动和 Caddy 签发本地证书。以下 PowerShell 示例沿用部署文档的配置目录和默认端口，使用已安装 `websockets==15.0.1` 的 Python 3.10+ 测试环境。证书只传给本次客户端，不修改系统信任库。

```powershell
$local = Join-Path $env:TEMP 'pwim-dev-config'
docker compose --env-file "$local/compose.env" -f deploy/compose.yaml cp caddy:/data/caddy/pki/authorities/local/root.crt "$local/root.crt"
python backend/java/verify-deployment.py --ca "$local/root.crt" --port 8443 --isolated
```

`--isolated` 表示已确认目标为隔离测试环境。每次执行都会在 localhost 的指定端口创建三个随机测试账号、两条好友关系、私聊和群组数据，退出后仍保留在测试卷中。不要对共享环境运行。脚本使用正常 Python 断言模式，检查 TLS、未授权请求、注册登录、刷新重放、好友及群操作、分页、WebSocket 绑定、替换和退出关闭。成功时输出六行 PASS，任一失败返回非零。撤销通知也能由数据库定时复核触发，自动发布能力须另行验证。

## 后续接入约定

- Core 接口放在 `core.persistence`，XML 放在 `src/main/resources/mappers/core/`；Gateway 接口放在 `gateway.persistence`，XML 放在 `mappers/gateway/`。
- 使用显式构造器结果映射和绑定参数。UUID 经共享 TypeHandler 处理；不启用二级缓存，本地缓存范围为 `STATEMENT`。
- Core 的 Mapper 和 `TransactionTemplate` 共用同一个 `DataSource`。业务组件通过 Spring 构造器注入；后续后台任务由 Spring 管理生命周期。
- Gateway 只装配会话查询 Mapper；真正的禁止写入必须由 PostgreSQL 账号权限落实，不能仅凭 Java 接口声明。
- `UserMapper` 管理注册及查询，`SessionMapper` 管理会话锁、替换、轮换和退出；`GatewaySessionMapper` 只读取会话槽与撤销原因。
- Windows 登录请求使用 `clientType=DESKTOP`、`protocolVersion=1`、`deviceId` 和 `clientVersion`；WebSocket 信封版本为 `1.0`，先发送 `auth.bind`，收到 `auth.ack/status=bound` 后才视为已绑定。URL 不接受查询参数。
- `RevocationWriter.enqueue(eventId,userId,sessionId,reason)` 由当前 `TransactionTemplate` 事务调用，适配器必须强制加入该事务；失败向外传播。理由限定 `LOGOUT`、`REPLACED`、`REVOKED`。后续后台发布器仍由丁维护。
- 未绑定连接不能发送 `message.send`。已绑定连接仅在 Core 提交成功且 Gateway 核对回执后收到成功 ACK。连接中断且结果未知时，重试须沿用原请求号。
- 访问令牌到期仅关闭旧连接（轮询关闭码 1008、原因 AUTH_TOKEN_EXPIRED），不发送会话撤销通知；客户端可刷新后新建连接并重新绑定。主动刷新成功后也应关闭旧连接，以新令牌建立新连接；同一连接不支持再次 auth.bind。真正的 REPLACED/LOGOUT/REVOKED 通知只影响匹配的旧 sessionId，不能清除新会话。

任务与交接见 [Java 工作记录](../../docs/java-work.md)。
