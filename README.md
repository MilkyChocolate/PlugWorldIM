# PlugWorldIM

[项目仓库](https://github.com/MilkyChocolate/PlugWorldIM) · CST3492 四人课程项目

Windows 即时通信桌面应用：账号、好友、私聊、群聊、按账号隔离的离线历史与断线恢复。当前仅建立协作与检查入口，没有接收产品源码，没有可运行客户端、Java 服务或安装包。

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

## 后续产品环境（尚未验证）

Windows 10/11 x64、WebView2、MSVC/Windows SDK、Node.js 22、Rust MSVC；Java 21、Maven 3.9、Docker Desktop/Compose v2。Java 21、Spring Boot 3.5、MyBatis Starter 3.0.5、PostgreSQL 16、NATS 和 Caddy 为方案约束，依赖实际解析与集成测试后才标为可用。

产品构建命令待接收代码后由各模块负责人建立。本地迁移来源文件不属于产品依赖，不得被构建、测试、部署或 CI 读取。

## 当前限制

PW-00 初始化已发布，main 保护已启用并回读验证；本分支的流程文档修订待 PR 合入。PR 可由作者使用自己的 GPT 辅助审核并记录自查后自行合并，必需批准人数为 0，仍需通过 CI 并与最新 main 同步。PW-01 只有来源入口与盘点准备，源码获取、许可和公开分发条件尚未核验。六项产品验收均未运行，不提前创建课程标签。
