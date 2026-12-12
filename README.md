# PlugWorldIM

[项目仓库](https://github.com/MilkyChocolate/PlugWorldIM) · CST3492 四人课程项目

Windows 即时通信桌面应用：账号、好友、私聊、群聊、按账号隔离的离线历史与断线恢复。主线已包含消息校验、同步游标、撤销事件等独立 Java 组件，完整服务、桌面和安装包仍待集成。

## 开始工作

先读 [工作约定](AGENTS.md)、[当前任务](docs/tasks.md)、[范围与盘点](docs/scope.md)，再按 [协作流程](docs/teamwork.md) 认领任务。验收使用 [六场景表](docs/acceptance.md)，AI 辅助过程使用 [AI4SE 记录](docs/ai4se/README.md)。

## 本地检查

要求 Git 和 Windows PowerShell 5.1 或 PowerShell 7。已在 Windows PowerShell 5.1 实际执行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-bootstrap.ps1
```

脚本检查协作文件、唯一任务/验收编号、相对链接及 Git 索引中的禁止路径。退出码 0 表示初始化结构检查通过，不代表产品功能通过。隔离副本负例与干净检出结果见 [验证记录](docs/bootstrap-validation.md)。

CI 使用 PowerShell 7 运行同一脚本；远端 main 的 [Bootstrap 作业](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/48962822249/job/150595722780)已实际通过。后续变更仍需在最终候选提交重新检查。

### 消息与同步组件

在仓库根目录使用 PowerShell 7 和支持 `javac --release 21` 的 JDK 运行以下命令。测试覆盖输入校验、用户游标和撤销事件模型，无需数据库或 NATS。数据库事务、服务接线和客户端联调见[集成验证清单](docs/ding-integration-cases.md)。

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1
```

## 后续产品环境（尚未验证）

Windows 10/11 x64、WebView2、MSVC/Windows SDK、Node.js 22、Rust MSVC；Java 21、Maven 3.9、Docker Desktop/Compose v2。Java 21、Spring Boot 3.5、MyBatis Starter 3.0.5、PostgreSQL 16、NATS 和 Caddy 为方案约束，依赖实际解析与集成测试后才标为可用。

完整构建命令待各模块负责人验证。本地迁移来源文件不属于产品依赖，不得被构建、测试、部署或 CI 读取。

## 当前限制

[PR #28](https://github.com/MilkyChocolate/PlugWorldIM/pull/28) 已合入协作流程。按[工作约定](AGENTS.md)在个人分支完成作者自查、同步和 CI，再经 PR 集成。

[PW-01 总任务 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) 已汇总[四人首轮证据](docs/inventory.md)及[客户端接口答复](docs/desktop-inventory.md)。使用与分发条件、正式 Schema 和跨模块联调仍有缺项，六项产品验收均未运行。
