# PlugWorldIM

[项目仓库](https://github.com/MilkyChocolate/PlugWorldIM) · CST3492 四人课程项目

Windows 即时通信桌面应用，目标包括账号、好友、私聊、群聊、按账号隔离的离线历史与断线恢复。主线已包含 Java 双角色服务基础、鉴权与 WebSocket 身份绑定，以及消息校验、同步游标和撤销事件组件。桌面和 SDK 已可独立构建，完整消息链路及安装版联调待验。

## 开始工作

先读 [工作约定](AGENTS.md)、[当前任务](docs/tasks.md)、[范围与盘点](docs/scope.md)，再按 [协作流程](docs/teamwork.md) 认领任务。验收使用 [六场景表](docs/acceptance.md)，AI 辅助过程使用 [AI4SE 记录](docs/ai4se/README.md)。

## 本地检查

要求 Git 和 Windows PowerShell 5.1 或 PowerShell 7。已在 Windows PowerShell 5.1 实际执行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-bootstrap.ps1
```

脚本检查协作文件、唯一任务/验收编号、相对链接及 Git 索引中的禁止路径。退出码 0 表示初始化结构检查通过，不代表产品功能通过。隔离副本负例与干净检出结果见 [验证记录](docs/bootstrap-validation.md)。

CI 使用 PowerShell 7 运行初始化检查。main 的 [Bootstrap 作业](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49221685335)已在 `88d25bd` 通过。后续变更仍需在最终候选提交重新检查。

### Windows 桌面与 SDK

使用 Windows x64、WebView2、PowerShell 7、Node.js 22.13+、Rust MSVC、Visual Studio C++ 工具及 Windows SDK。在 x64 开发者 PowerShell 从项目根目录运行以下命令。

```powershell
./scripts/verify-client.ps1 -Package
```

脚本按锁文件安装前端依赖，运行 SDK、桌面和 Rust 测试，生成本机 NSIS 安装包。省略 `-Package` 可跳过打包。默认输出目录为 `clients/desktop/src-tauri/target/x86_64-pc-windows-msvc/release/bundle/nsis/`，设置 `CARGO_TARGET_DIR` 时使用该目录作为目标根。当前固定服务入口为 `https://localhost:8443`。见[验证与待联调项](docs/desktop-inventory.md)。

### Java 鉴权与会话

使用 JDK 21 和 Maven 3.9 在仓库根目录运行以下命令。首次执行需要下载依赖，测试会启动并关闭隔离的 PostgreSQL 和本地 HTTP、WebSocket 服务。

```powershell
mvn -B -f backend/java/pom.xml clean verify
```

见 [Java 服务说明](backend/java/README.md)、[Outbox 接线](backend/java/OUTBOX.md)和[客户端接口核对](docs/desktop-inventory.md)。部分测试使用最小 Schema，鉴权与撤销集成测试还在隔离库执行[正式 DDL](contracts/database/README.md)。默认 Core 已加载撤销写入器。NATS 调度与消费、Caddy HTTPS/WSS 仍需联调。

### 消息与同步组件

在仓库根目录使用 PowerShell 7 和支持 `javac --release 21` 的 JDK 运行以下命令。测试覆盖输入校验、用户游标和撤销事件模型，无需数据库或 NATS。数据库事务、服务接线和客户端联调见[集成验证清单](docs/ding-integration-cases.md)。

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1
```

### 部署配置

在仓库根目录使用 Python 3.10+ 运行配置检查。完整检查还需 Docker Desktop 和 Compose，并会启动隔离的 PostgreSQL、NATS 和 Caddy。

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/verify-deploy-config.ps1 -OfflineOnly
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/verify-deploy-config.ps1
```

检查会在系统临时目录自动生成一次性凭据，无需提供已有凭据。手动部署见[部署说明](deploy/README.md)。运行检查时请让检出目录位于系统临时目录之外，否则拒绝仓库内写入的测试可能误把目标视为允许的临时路径。完整检查包含密码认证、迁移门槛和受信任 TLS 健康探针，未启动 Java 业务服务。

## 产品环境与验证范围

Java 模块已在隔离环境验证 Spring Boot 3.5、MyBatis Starter 3.0.5 和 PostgreSQL 16，详见[复测记录](docs/inventory.md)。桌面目标环境为 Windows 10/11 x64、WebView2、MSVC/Windows SDK、Node.js 22 和 Rust MSVC。桌面本机打包已通过。Docker Desktop / Compose v2 下包含 NATS、Caddy 的完整部署仍待验证。

完整构建命令待各模块负责人验证。本地迁移来源文件不属于产品依赖，不得被构建、测试、部署或 CI 读取。

## 当前限制

[PR #28](https://github.com/MilkyChocolate/PlugWorldIM/pull/28) 已合入协作流程。按[工作约定](AGENTS.md)在个人分支完成作者自查、同步和 CI，再经 PR 集成。

[PW-01 总任务 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) 已汇总[四人首轮证据](docs/inventory.md)及[客户端接口答复](docs/desktop-inventory.md)。使用与分发条件、部署权限和跨模块联调仍有缺项，六项产品验收均未运行。
