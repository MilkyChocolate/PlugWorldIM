# Java 持续集成

甲维护 [Java 工作流](../.github/workflows/java.yml)，乙维护[完整验证入口](../backend/java/README.md#java-完整验证入口)。见 [#8](https://github.com/MilkyChocolate/PlugWorldIM/issues/8) 和 [#70](https://github.com/MilkyChocolate/PlugWorldIM/issues/70)。

每次 PR 和 main 推送分别运行 `verify-bootstrap` 与 `verify-java`。合并前核对两项对应最新提交且全部通过。此变更没有调整分支保护。

## 如何复现和排查

1. 在干净检出中准备 JDK 21、Maven 3.9.15、Python 3、psql 16 和 NATS Server 2.10.29。CI 使用 Ubuntu 24.04，解压前校验 Maven Central 的 SHA-512 和 NATS 发布页 SHA256SUMS。工具准备失败时先检查版本、下载和校验值。
2. 在仓库根目录运行 `pwsh -NoProfile -File ./backend/java/verify-java.ps1`。如工具不在 PATH，按后端说明指定程序路径。使用临时 PostgreSQL 和本机 NATS，不需要部署环境的账号或数据库。
3. 验证先执行 clean verify，再对同一 JAR 运行 PackagedRolesIT。缺少必跑报告、有跳过、失败或错误、制品摘要发生变化都会失败。失败时查看工作流中的套件名，在隔离环境复现后检查本机日志。不要向 Issue 附原始报告、凭据或本机属性。
4. 成功后下载对应运行的 `java-verification`，其中只含 `java-verification.json`，保留 14 天。按提交记录 JAR 名、SHA-256、总数、套件计数和失败、错误、跳过数。不同运行的打包时间等可能改变摘要，同一次运行内须一致。

验证范围不含容器部署、桌面安装或全员场景。若工作流本身有问题，保留失败记录，通过修复 PR 或回退引入该工作流的合并提交恢复。
