# main 保护准备与实际状态

状态：PREPARED，等待负责人看到实际检查及以下完整规则后明确确认；尚未写入远端设置。本记录不能作为保护已启用的证明。

## 2026-12-12 实际检查

- 远端 main 已存在，提交为 0ddf8d4a02c6098aba7b1a8439bf95ad38237802，与本地 main 一致；已有组员分支与 PR，不再采用空仓库首次推送流程。
- 仓库公开，当前操作者对 MilkyChocolate/PlugWorldIM 有 admin 权限。
- GitHub 连接器的传统保护 GET 返回 403（integration 权限不足）；改用操作者已有本地 Git 凭据只在内存调用 GET，返回 404 Branch not protected，确认 main 尚无传统分支保护。查询仓库 rulesets 返回空列表。
- 真实检查名 verify-bootstrap，GitHub Actions App ID 15368；main 的 [Actions 作业](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/48962822249/job/150595722780)已成功，现有 PR 的 Bootstrap 运行也成功。此状态更新了较早复核中的“Actions 未运行”快照，不代表其他验收通过。
- 本次文档在本地 chore/PW-00-main-protection 分支修改。原有未跟踪 docs/c-task-breakdown.md 归其他工作，保留且不暂存。

## 拟写入的规则

目标仅为 MilkyChocolate/PlugWorldIM 的 main。拟调用 GitHub REST PUT /repos/MilkyChocolate/PlugWorldIM/branches/main/protection，完整请求体为 [JSON 配置](../.github/main-branch-protection.json)。

| 配置 | 拟设置值 / 效果 |
| --- | --- |
| 必须通过 PR | required_pull_request_reviews 启用；不设置绕过账号、团队或应用 |
| 独立批准 | 至少 1 人批准；新改动撤销旧批准，最终版本重新评审 |
| 管理员遵守 | enforce_admins=true，日常操作不绕过规则 |
| 必需检查 | verify-bootstrap，绑定 GitHub Actions App 15368 |
| 与 main 同步 | strict=true，合并前功能分支必须包含最新 main；团队在功能分支 rebase 后复测 |
| 评审讨论 | 所有讨论解决后合并 |
| 强推 / 删除 | main 两者均禁止；功能分支不受此条 main 规则限制 |
| 正常合并 | main 不锁定；按既定方案使用 PR 合并提交，不改变仓库现有合并方式设置 |

分支最新状态及成功检查是服务端可强制执行的要求，团队的具体 rebase 操作写入 [AGENTS](../AGENTS.md)。该配置不要求线性历史，以保留当前合并提交方案。

参考 [GitHub 分支保护说明](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches)与 [REST API](https://docs.github.com/en/rest/branches/branch-protection#update-branch-protection)。

## 授权后的执行与验证

1. 再读 main、传统保护及 rulesets；若期间已有规则，先比较并保留，不直接覆盖。
2. 负责人明确批准本配置后，通过已有本地管理员认证在内存发起一次 PUT，不打印或保存凭据。
3. GET 回读保护，逐项核对 PR、批准数、检查名与 App ID、strict、管理员、强推及删除设置；再查 main protected 状态。
4. 记录真实响应、时间及最终状态。失败时如实报告，不能仅凭 JSON 文件或成功的本地测试宣称启用。
5. 不通过故意推送 main、创建破坏性提交或真实强推验证。本文档与配置随后通过本分支 PR 审核；本轮不改现有 Issues、PR 或组员分支。
