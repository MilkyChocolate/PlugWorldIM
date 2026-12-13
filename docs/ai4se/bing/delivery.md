# 阶段交付与后续边界

整理日期：2026-12-14；负责人：丙（MilkyChocolate）；工具：Codex；历史模型：未知。此文是据真实会话及公开工程证据补整理的交接，交付状态截至本次整理时，不代表完成整个课程项目。

## 真实要求与交付选择

负责人要求“和任务有关的内容一律都可以在github上留痕”，随后持续要求更新 Issue 原始 TODO、检查成员依赖，并指出 #40 阶段清单与完整验收范围不一致。AI 的交付回应是保留 PR、实际提交、验证和未完成项，不另交一份仓库任务拆分计划。

负责人在明确边界后决定先合 #40，把健康探针及 Compose 接入交乙，让乙、丁自行对齐生产 NATS 的连接、调度和消费；丙保留 #22 的整体验证。AI 没有把这一决定描述成探针、真实 Java 或 NATS 链路已经验证通过。

## 已交工程产物

| 工作 | 实际交付 | 截至整理时的结论 |
| --- | --- | --- |
| #16 盘点 | [Issue #16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 记录、交给甲的汇总输入 | DONE；不为纯盘点再制造产品 PR，也不等同业务完成 |
| #19 正式迁移 | [PR #34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34)，合并 [40c85a4c760503703035d52c6ee9bb2988fe0df4](https://github.com/MilkyChocolate/PlugWorldIM/commit/40c85a4c760503703035d52c6ee9bb2988fe0df4) | 代码已合、56 项通过；Issue 仍 IN_REVIEW，锁协议与成员版本约定未完 |
| #20 数据库权限 | [PR #36](https://github.com/MilkyChocolate/PlugWorldIM/pull/36)，合并 [c3563c9a21d8b89ab8e40d988060665c74a0b4f6](https://github.com/MilkyChocolate/PlugWorldIM/commit/c3563c9a21d8b89ab8e40d988060665c74a0b4f6) | DONE；20 项权限验收及 main 复测，密码握手的当时限制见测试记录 |
| #21 部署配置 | [PR #40](https://github.com/MilkyChocolate/PlugWorldIM/pull/40)，合并 [4fa534f8c5dab14e4619c44ea730efa4da9fcef9](https://github.com/MilkyChocolate/PlugWorldIM/commit/4fa534f8c5dab14e4619c44ea730efa4da9fcef9) | 调整范围后 DONE；7 项部署验收、main 复测与 CI 成功 |

读者可从 `contracts/database/README.md` 运行迁移/角色流程，从 `deploy/README.md` 准备独立本地配置与基础服务。停容器不等于回退 schema；保留卷是正常停止行为，破坏性回退仍需备份与显式保护。提交与 CI 是本项目工程阶段的证据，不是安装包或课程最终提交凭证。

## 给成员的具体交接

- [乙的 PR #38 评论](https://github.com/MilkyChocolate/PlugWorldIM/pull/38#issuecomment-7676780490)：健康探针及 Compose 接入、生产连接与 Gateway 接线；该评论只要求乙的事项。
- [丁的 Issue #12 评论](https://github.com/MilkyChocolate/PlugWorldIM/issues/12#issuecomment-7676853594)：Outbox 周期发布、失败重试、停止与重启恢复，和乙对齐实际生命周期装配。
- [我们自己的 #19 协作请求](https://github.com/MilkyChocolate/PlugWorldIM/issues/19#issuecomment-7676195661)：提出锁顺序、成员事件字段的具体问题及证据要求；提案不能冒充已获相关成员同意。

这些通知基于负责人的明确授权；通知位置也按负责人的后续纠正进行了调整。其他成员 PR 中自行报告的测试不能算作丙复测。

## 下一步和最终交付状态

[#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22) 保留真实 Java 构建和六服务运行、HTTPS 注册登录、WSS 身份绑定、NATS 链路及恢复验证；当前缺少相关最小接线交付，BLOCKED，完整运行 NOT_RUN。

负责人最新指令是先补齐丙 AI4SE 证据，再开始 [#23](https://github.com/MilkyChocolate/PlugWorldIM/issues/23)。补录不冒记 #23 已实现；开工时应核对好友契约、事件接收方、事务及锁顺序，明确代理文件范围和真实并发/回滚验收，再记录实际变更。

Windows 安装版联合验收、英文报告、20 分钟全员英文展示、ZIP 解压复现均为 NOT_RUN。本次工程阶段交付不能填成这些项目已经 DONE。后续每次 PR 应同步更新本目录并保留真实失败与人工取舍，不再等最终报告时补猜。
