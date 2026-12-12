当前任务：PW-00；状态：IN_PROGRESS（初始化已发布，主分支保护已启用并核验）；实际执行者：丙；下一步：完成本分支作者自查，获准推送后经 PR 合入流程修订。PW-01 为 BLOCKED（盘点准备已建立，源码与许可未核验）。

# 任务表

编号为稳定工作编号，GitHub 号单独映射。2026-12-12 已查询 open/closed 范围，共 8 个 open Issues，无 closed 结果；全部由 Anran-code 创建，原内容与指派不变。#2 为乙的盘点分工，不充当 PW-01 全员总任务。其余待建项只有负责人授权后再查重创建。

| 编号 | 标题与范围 | GitHub Issue | 负责人 / 可协助复核者（非合并门槛） | 依赖 | 状态 | 最低验收 / 证据 |
| --- | --- | --- | --- | --- | --- | --- |
| PW-00 | 协作入口、模板、基础检查 | 待授权创建 | 丙（本轮额外承担） / 乙（可选） | 无 | IN_PROGRESS | 初始化与远端 CI 已通过，main 保护已核验（批准 0）；[实际验证](bootstrap-validation.md)；本分支修订待 PR 合入 |
| PW-01 | 代码、许可、构建依赖与协议清单 | 总任务待授权；乙分工 [#2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2) | 甲 / 全员 | PW-00 | BLOCKED | 逐项可追溯、缺项有负责人、独立性验证；[盘点准备](inventory.md) |
| PW-02 | 数据迁移、PostgreSQL、NATS 与部署 | 待授权创建 | 丙 / 丁 | PW-01 | TODO | 空库、重入、带数据升级、约束测试；NOT_RUN |
| PW-03 | Java 装配、Gateway、CoreAuth 与鉴权 Mapper | [#1](https://github.com/MilkyChocolate/PlugWorldIM/issues/1)，子任务 #3–#8 | 乙 / 丙 | PW-01、PW-02 | BLOCKED | 登录、刷新、替换、退出、只读角色与 XML 实测；NOT_RUN |
| PW-04 | Windows 工作区、SDK 与安装包 | 待授权创建 | 甲 / 乙 | PW-01 | TODO | 构建、离线、账号隔离、原生能力及安装；NOT_RUN |
| PW-05 | 好友、私聊、群与 HTTP 文档 | 待授权创建 | 丙 / 丁 | PW-02、PW-03 | TODO | 并发加好友、唯一私聊、群回执与权限；NOT_RUN |
| PW-06 | 消息、Outbox 与 WSS 文档 | 待授权创建 | 丁 / 甲 | PW-02、PW-03 | TODO | ACK 时机、重试、冲突、回滚、发布恢复；NOT_RUN |
| PW-07 | 用户状态与会话增量同步 | 待授权创建 | 丁 / 甲 | PW-05、PW-06 | TODO | 缺口、连续分页、断线、非成员拒绝；NOT_RUN |
| PW-08 | ACK 丢失联调，客户端/服务端各一子任务 | 待授权创建 | 甲、丁 / 乙、丙 | PW-04、PW-05、PW-06 | TODO | 同请求关联界面、服务、SQL 证据；NOT_RUN |
| PW-09 | Windows 安装版联合验收 | 待授权创建 | 甲 / 全员 | PW-07、PW-08 | TODO | 同提交六项验收、Swagger UI 可用；NOT_RUN |
| PW-10 | 英文报告、20 分钟全员英文展示、ZIP | 待授权创建 | 全员 / 甲汇总 | PW-09 | TODO | 五阶段证据、贡献差异、ZIP 解压复现；NOT_RUN |

状态：TODO、IN_PROGRESS、IN_REVIEW、BLOCKED、DONE。依赖未满足不启动业务实现。

负责人最新确认所有 PR 可由作者用自己的 GPT 辅助审核、记录自查后自行合并，不要求其他成员批准；表中复核者为可协助人员。跨模块契约仍需对齐，CI 与真实测试要求保留。

负责人已确认本人为丙，PW-00 因其创建仓库而由丙实际承担，覆盖初始表中此任务的甲执行安排；其余任务及目录职责保持既定分工。逐条完成度见 [初始化复核](bootstrap-audit.md)。

## 已有乙任务索引（只引用）

- [#1 PW-03 总任务](https://github.com/MilkyChocolate/PlugWorldIM/issues/1)
- [#2 PW-01 乙盘点](https://github.com/MilkyChocolate/PlugWorldIM/issues/2)
- [#3 PW-03-A 构建与双角色](https://github.com/MilkyChocolate/PlugWorldIM/issues/3)
- [#4 PW-03-B 数据源/Mapper/事务](https://github.com/MilkyChocolate/PlugWorldIM/issues/4)
- [#5 PW-03-C Gateway 与 WSS](https://github.com/MilkyChocolate/PlugWorldIM/issues/5)
- [#6 PW-03-D 注册/登录/查询](https://github.com/MilkyChocolate/PlugWorldIM/issues/6)
- [#7 PW-03-E 刷新/替换/退出/撤销](https://github.com/MilkyChocolate/PlugWorldIM/issues/7)
- [#8 PW-03-F XML/容器/集成](https://github.com/MilkyChocolate/PlugWorldIM/issues/8)

PW-08 后续需拆为甲的客户端重试和丁的服务端幂等两个子任务，互引证据。PW-01 全员确认并验证后才可标记 course-base；六项验收与交付复核后才可标记 course-v1.0，本轮均不创建。
