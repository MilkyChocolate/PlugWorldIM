# 初始化验证记录

2026-12-12。此记录仅针对 PW-00，不代表产品验收通过。

环境初检：Git 2.45.2.windows.1、Windows PowerShell 5.1.19041.7844；gh 与 PowerShell 7 不在 PATH，标准 PowerShell 7 安装路径不存在。Java 命令来自 JDK 25 安装目录，不满足方案要求的 Java 21；Maven、Rust/Cargo 未在 PATH 中发现。Node/npm/Docker 命令存在，但本轮未验证版本或运行服务。无需产品工具即可执行初始化检查。

Git 根目录与目标仓库匹配，origin 拉取/推送地址正确，main 未出生，无已有工作树文件与提交。远端 ls-remote 成功、无引用，GitHub 连接账号 MilkyChocolate，公开仓库权限含 admin/push。已有 8 个 open Issues 全部保留，未修改。Git 的目录所有者与沙箱执行用户不同，检查命令仅使用本目录的临时 safe.directory 参数，没有全局信任例外。

以上为初始化前快照。其后已以本人确认的 Julia 署名创建本地提交 e93ad963e910b35f22cb0c3099ef04c927b9c657。负责人明确本人为丙，由丙额外承担本轮初始化；不能因其创建仓库而归为甲。

本地配置 Git 作者名 Julia，负责人已明确确认使用现有真实署名进行本轮初始化提交；不代设身份。首次远端推送仍待单独明确授权。

| 检查 | 退出码 / 实际结果 |
| --- | --- |
| 来源忽略规则，复制前及复制后 git check-ignore -v | 0，命中根目录精确规则 |
| 来源 git ls-files --error-unmatch | 1，预期结果：未跟踪；只读属性为 True |
| 正常初始化脚本 | 0；必需文件、任务/验收编号、相对链接检查通过 |
| 隔离副本缺必要文件 / 文件仅空白 | 各 1，分别识别缺失与空文件 |
| 隔离副本重复任务编号 / 验收编号 | 各 1，分别识别 PW-00 与 AT-06 重复 |
| 隔离副本坏行内/引用链接、未定义引用、缺锚点、越界链接 | 各 1，输出对应原因 |
| 隔离副本强制暂存 .env / 虚拟来源文件 | 各 1，识别禁止索引路径；只使用无秘密的虚拟输入 |
| 样例和锁文件 / 恢复完整副本 / 干净检出 | 各 0；来源文件未进入临时提交或干净检出 |
| 真实项目提交 e93ad96 的干净克隆 | 0；克隆 HEAD 与真实提交一致，17 个索引文件检查通过，来源文件不存在 |
| git diff --cached --check / 敏感信息复核 | 0；17 个本轮文件已暂存，差异检查通过；本地静默扫描未发现来源 URL/版本标记或常见凭据格式 |
| 远端 Actions / 分支保护 / 产品测试 | NOT_RUN / 未修改 / NOT_RUN |

实际命令：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-bootstrap.ps1
```

测试脚本退出 0，共 15 个断言通过（正常与恢复场景退出 0，故障场景退出 1）。脚本仅复制 Git 可见的公开文件，在系统临时目录建立隔离仓库，提交虚拟测试快照并进行本地干净克隆；其显式虚拟作者不用于项目提交。真实来源文件从未复制到测试副本。测试临时目录保留供复查，具体位置由脚本输出，不写入公开材料。

额外本地检查：来源附件与根目录副本字节一致；只读且被忽略、未跟踪。静默扫描仅在内存提取来源 URL/版本标记与公开文件比对，不输出来源值。此扫描是泄露检查，不是源码授权或许可核验，亦不替代人工复核。首次提交前再次查询远端成功，仍无分支/标签；无 PR 或远端 Actions 结果。

首次运行发现临时 Git 信任路径需规范为正斜杠，修复后复测通过；本地无 PowerShell 7，尚未验证该版本与远端 Actions。CI 定义将运行两个脚本，不依赖产品目录。

负例不修改真实验收项。远端发布待负责人授权，发布前重新查询远端与全部 Issues。

复核时再次成功查询远端，无分支/标签；Issue 搜索仍为 #1–#8 共 8 项，全部 open，仅只读查询。真实提交干净克隆最初受沙箱所有者信任检查阻止，随后仅向 clone 的 upload-pack 子进程传递本项目 .git 目录的临时信任参数，克隆及验证成功，未更改全局 Git 配置。

## 后续状态更新：主分支保护

2026-12-12：远端 main 已存在于 0ddf8d4a02c6098aba7b1a8439bf95ad38237802，实际 [Bootstrap 作业](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/48962822249/job/150595722780)已成功；以上“远端无引用/Actions 未运行”为此前快照。

负责人明确采用作者使用自己的 GPT 辅助审核、记录自查后自行合并，覆盖原先独立批准要求。GitHub 作者不能正式批准自己的 PR，因此设置 required_approving_review_count=0，仍要求通过 PR。

22:24（Asia/Singapore）通过操作者已有认证设置并 GET 回读验证 main 保护：protected=true、必需批准 0、require_last_push_approval=false、require_code_owner_reviews=false、GitHub Actions App 15368 的 verify-bootstrap 必需且 strict=true、enforce_admins=true、allow_force_pushes=false、allow_deletions=false、required_conversation_resolution=true、lock_branch=false。写入前确认无已有传统保护或 rulesets；认证仅在内存处理，未显示或保存凭据。未用真实直接推送或强推做破坏性验证。

保护方案说明文档按负责人要求删除，配置保留在 .github/main-branch-protection.json。AGENTS、协作流程及 PR 模板同步为作者自查自合并。本次只写入分支保护，没有推送本地功能分支、创建/修改 Issues 或改动组员 PR。
