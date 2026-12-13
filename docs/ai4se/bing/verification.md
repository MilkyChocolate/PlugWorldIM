# 测试、GPT 自查与复测证据

整理日期：2026-12-14；负责人：丙（MilkyChocolate）；工具：Codex；历史各轮模型：未知。测试与主代理复核均为 AI 辅助作者自查，不是其他成员独立批准。此文从真实 PR、会话及提交补整理，不新增或推算历史测试结果。

真实提示片段：

> 先rebase到最新origin main，看看大家改了什么。

> 有影响得先rebase然后修，没影响也得rebase到最新main。

AI 执行摘要：核对其他成员新代码对 DDL、权限、配置的影响，同步个人分支，重新核对最终差异并运行适用测试；PR 合并后再在 main 复测。主代理没有仅凭子代理“已通过”就把任务标记完成。

## 各阶段真实结果

| 阶段、已合入版本 | 环境及命令入口 | 实际结果与边界 | 公开证据 |
| --- | --- | --- | --- |
| #19 / `40c85a4` | Windows、Python、隔离 PostgreSQL 16；`powershell -NoProfile -File scripts/verify-data-migrations.ps1`，需按数据库说明提供测试连接 | 退出码 0；56 项：16 离线、18 真实 PostgreSQL 迁移机制、22 正式 schema；合入 main 后复测通过 | [PR #34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34)、[CI 49109110502](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49109110502) |
| #20 / `c3563c9` | Windows、Python、隔离 PostgreSQL 16；`powershell -NoProfile -File scripts/verify-db-permissions.ps1` | 退出码 0；20 项真实 LOGIN 角色权限测试，main 复测 34.975 秒；该次 loopback trust 未验证密码握手，SCRAM 为 NOT_RUN | [PR #36](https://github.com/MilkyChocolate/PlugWorldIM/pull/36)、[main CI 49131488666](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49131488666) |
| #21 / `4fa534f` | Windows、Docker Engine/Compose、PostgreSQL 16.16、NATS 2.10.29、Caddy 2.11.9；`powershell -NoProfile -File scripts/verify-deploy-config.ps1` | 退出码 0；7 项：2 配置、5 真实 Docker；main 复测 22.366 秒；含 SCRAM 正/错密码、TLS、迁移失败门槛与持久化；未启动真实 Java | [PR #40](https://github.com/MilkyChocolate/PlugWorldIM/pull/40)、[main CI 49139912817](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49139912817) |

三个测试数字是不同阶段和提交的验收，不能相加称为同一个最终版本的全量套件。CI 成功也不替代本地 PostgreSQL/Docker 实测；Actions 的具体检查范围以该次运行日志为准。#21 的密码握手测试补充了部署阶段证据，不追改 #20 当时的 NOT_RUN。

实际提交核验入口：[40c85a4](https://github.com/MilkyChocolate/PlugWorldIM/commit/40c85a4c760503703035d52c6ee9bb2988fe0df4)、[c3563c9](https://github.com/MilkyChocolate/PlugWorldIM/commit/c3563c9a21d8b89ab8e40d988060665c74a0b4f6)、[4fa534f](https://github.com/MilkyChocolate/PlugWorldIM/commit/4fa534f8c5dab14e4619c44ea730efa4da9fcef9)。

最终 #40 main 还通过初始化检查，检查 115 个路径。这里只记录真实结果；当前文档补录并不意味着重新执行了产品测试。

## 失败、诊断和复测

| 阶段 | 最初问题 | AI 诊断与修正 | 人类取舍和最终证据 |
| --- | --- | --- | --- |
| #34 | 首轮出现 1 个错误；外键负例先触发另一项 CHECK | 调整测试数据，让负例只违反目标外键；不删除正式约束 | 修正为 AI 技术判断，未冒记负责人逐行批准；最终 56 项通过见 #34 |
| #36 | 测试 SQL 提取器误纳入 `resultMap` | 只提取真正 SQL 节点；主代理补查系统 ACL、默认权限及新 Outbox SQL | 用户选择主代理验收流程；具体修复由 AI 完成；20 项通过见 #36 |
| #40 | 第一轮 5 PASS、2 FAIL；密码正例失败 | Windows 文本 stdin 将 LF 变为 CRLF，读入密码多 CR；改 UTF-8 字节输入输出，全量复测 | 未放宽密码或角色校验；7 项通过，合后 main 再跑 7 项见 #40 |

其他实质自查：默认拒绝的迁移 Docker 构建上下文、管理员与 migrator 的执行身份、迁移失败精确退出码与应用确实未启动、Gateway 不能读敏感列或写 DDL。它们是主代理提出的技术验收要求；负责人的实际决定是采用自查/分支流程、纠正范围和授权阶段合并。

## 测试隔离和未执行项

数据库测试使用隔离实例；部署测试生成唯一 Compose 项目，删除前核验项目标签，只清理该次项目的容器和卷，不执行全局 prune。随机凭据仅本地生成，日志不上传秘密。

- #19 的业务锁协议及成员版本身份仍需确认，不能以 DDL 测试通过代替协议已冻结。
- Java 容器探针、默认 Core/Gateway 生产接线、NATS 周期发布与消费、HTTPS 业务和 WSS 身份绑定完整运行：本阶段 NOT_RUN，#22 等待最小交付。
- #23 好友双向并发/唯一私聊、业务事件事务回滚：尚未实现、NOT_RUN。
- Windows 安装版、同版本全场景联合验收、最终报告、展示与 ZIP 复现：NOT_RUN。
