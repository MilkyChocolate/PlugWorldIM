# 设计与协作取舍证据

整理日期：2026-12-14；人类负责人：丙（MilkyChocolate）；工具：Codex；历史各轮模型：未知。此文为事后证据整理，AI 回复以摘要呈现。

## 代理、分支与阶段 PR

真实提示：

> 分支都交给你来管理，我怕子代理搞不明白。你从远程最新开个工作分支并告诉我怎样开draft pr跟踪这个分支及派发的对应issue，好吗。

负责人也明确提出：

> 我觉得没有并行就没有必要开多分支，如有需要一个分支也是可以多次pr的。当然开到像PW-02这样的粒度也是要的。

AI 方案摘要：同一方向使用功能分支分阶段交付；主代理从最新 main 同步、控制准确文件范围、处理 rebase 与 PR；子代理只改认领 Issue 的文件并提供测试结果。前一阶段合并、同步 main 后再交下一阶段，PW-05 与数据部署方向分开。

人类采用理由：负责人明确把分支管理交主代理，避免子代理误操作；允许同方向多次 PR，减少没有并行价值的分支。实际采用作者 GPT 辅助自查、自行合并，不将子代理复核称为独立人审。所有代码仍经 PR、适用 CI 和合并后复测。

追问与修正：负责人发现 #16 原始 TODO 没有维护，要求同步“工作范围、交付与验收”的勾选；后续 #21 的阶段 TODO 与完整清单也发生过不一致，已按调整范围厘清。记录不把修正后的清单描述成从未出现过偏差。

## 数据库权限和部署边界

AI 技术设计摘要：管理员只用于建库/角色及授权；实际表迁移必须以专用 migrator 身份运行；Core 获业务所需 DML，Gateway 只读有限列。部署分三步：管理员初始化、migrator 执行受校验迁移、管理员授权；任何失败均返回非零，应用启动受迁移成功门槛约束。设计没有采用“管理员建好所有表后再假称隔离”的快捷路径。

真实实现依据：[c3563c9](https://github.com/MilkyChocolate/PlugWorldIM/commit/c3563c9a21d8b89ab8e40d988060665c74a0b4f6)，对应 `contracts/database/roles.sql`、`provision_roles.py` 与真实 LOGIN 权限测试；部署落在 [4fa534f](https://github.com/MilkyChocolate/PlugWorldIM/commit/4fa534f8c5dab14e4619c44ea730efa4da9fcef9) 的 `deploy/compose.yaml`、`migrate-entrypoint.py`。这些是 AI 提出并由自查与测试支持的技术取舍，未把逐条实现选择归为用户亲自设计。

主代理复核进一步要求：为迁移镜像使用默认拒绝、显式允许必要文件的 Dockerfile 专属构建上下文；不得把无关文件放入构建上下文。该要求是在代理初稿之后补充并实际验证的改进。

## 先交付已验证阶段

真实提示：

> 那我们就先合pr然后让乙自己去接入探针好了。

AI 回复与边界摘要：#21 已验证容器、数据库身份、迁移门槛与受信任 TLS；不能把这些当成 Java 健康、NATS 发送消费或 WSS 绑定证明。负责人授权先合 #40，把探针及 Compose 接入交乙，NATS 连接/装配交乙、调度及生命周期事项交丁协同；丙使用 #22 验证最终链路。

负责人随后纠正通知位置：乙的 #38 只写乙要做的事项；丁的通知放到他自己的相关 Issue。实际协作请求见 [#38 评论](https://github.com/MilkyChocolate/PlugWorldIM/pull/38#issuecomment-7676780490) 与 [#12 评论](https://github.com/MilkyChocolate/PlugWorldIM/issues/12#issuecomment-7676853594)。这是明确调整范围后的阶段交付，不是忽略未完成的运行验收。

锁顺序与成员事件版本身份仍需跨模块确认，不能把 AI 提案当成已获其他成员同意；状态以 [#19](https://github.com/MilkyChocolate/PlugWorldIM/issues/19)、[#24](https://github.com/MilkyChocolate/PlugWorldIM/issues/24) 的实际记录为准。
