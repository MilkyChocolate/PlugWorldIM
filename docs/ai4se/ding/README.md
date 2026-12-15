# 丁的 AI4SE 五阶段证据

整理日期：2026-12-15。人类负责人为丁（crimelody），范围为 PW-01 #11、PW-06 #12/#13、PW-07 #14 与 PW-08 #15。历史 PR 记录了 Codex/GPT 辅助开发和作者自查，但没有逐轮保存模型名称或完整提示；这些部分标为“未记录”，不推断为本次模型。本次文档整理使用 Codex（GPT-6）。本页依据本项目提交、Issue、PR 和本次对话补整理，不冒充开发当时的逐轮日志。AI 建议与作者实际决定分开写；其他成员的联验不算丁独立测试。

| 阶段 | 真实任务提示及 AI 产物 | 人工取舍、追问与修正 | 提交、验证及限制 |
| --- | --- | --- | --- |
| 需求 | [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) 要求盘点发送、ACK、Outbox、WSS、同步正反例和 SDK 对接；历史原始 AI 提示未记录。AI 辅助列出依赖与验收边界。 | 丁保留消息、同步与 Outbox 的职责边界；鉴权入口交乙，Schema 与好友/群生产者交丙，桌面交甲。不把盘点当作产品验收。 | [0c3f664](https://github.com/MilkyChocolate/PlugWorldIM/commit/0c3f664) 的阶段计划和[盘点](../../ding-inventory.md)。该提交证明记录存在，不证明每项判断均由 AI 首次提出。 |
| 设计与规划 | [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12) 要求撤销同事务写入、发布后标记、失败重投；[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) 要求稳定用户游标与连续分页。历史逐轮提示和模型未记录。AI 辅助检查锁序、错误传播与跨模块字段。 | 丁采用同源 Spring 事务、用户绑定签名游标及成员事件的平级 `userId`；好友/群事件由丙唯一写入。甲乙丙随后确认 sync 1.0 完整群历史范围，明确失权和自动复权延期，不增加新字段或 DDL。 | [b15d9b4](https://github.com/MilkyChocolate/PlugWorldIM/commit/b15d9b4) 撤销契约、[01e67a2](https://github.com/MilkyChocolate/PlugWorldIM/commit/01e67a2) 成员投影约定；最终决策见 #14，代码与测试另列。 |
| 实现 | [#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13) 与 #14 要求真实消息事务、幂等回执、Outbox 发布和增量查询。PR [#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) 的作者记录说明 GPT 辅助代码分析、测试设计和差异检查；历史完整提示未记录。 | 丁保留既有鉴权、Gateway/Core HTTP 入口和签名游标，采用真实 Mapper/XML、用户锁和提交后 ACK；未重复开发丙的业务事件生产者，也未新增失权协议。作者负责应用补丁、检查最终差异和提交。 | [3c44bbc](https://github.com/MilkyChocolate/PlugWorldIM/commit/3c44bbc) 消息事务、[31611f5](https://github.com/MilkyChocolate/PlugWorldIM/commit/31611f5) 同步查询；分别由 [#61](https://github.com/MilkyChocolate/PlugWorldIM/pull/61) 与 #85 交付。 |
| 测试与评审 | 丁要求检验并发重试、回滚、发布重投、权限、分页与重新入群历史；AI 辅助定位边界并补测试。历史逐轮测试提示未记录。 | #85 作者自查发现错误上游绑定和意外合并提交，保留备份、核对 range-diff 后在个人功能分支 rebase；没有改写 main。`2ab7c09` 的重新入群测试刻画既定历史策略，不代表客户端自动复权。丙、乙的确认及甲的联验是各自证据，不伪称丁的独立批准。 | [2ab7c09](https://github.com/MilkyChocolate/PlugWorldIM/commit/2ab7c09)；[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) 记录丁侧最终候选累计 38/38，但本页未找到该次数对应的完整命令与数值退出码，须在结单前补录。#85 较早候选 `3dce092` 的 37/37 不能与之相加；其命令、平台和失败复测见 PR。本次文档整理没有重跑 Java、PostgreSQL 或 NATS。 |
| 交付 | 本次用户明确提出“完成定稿契约”及“先更新仓库文档，另外目前是不是缺少AI辅助记录文档，补充完整”。AI 对照已确认的历史范围和错误映射更新 OpenAPI、同步说明，并梳理丁侧过期状态。 | 丁先前已确认按 sync 1.0 收口；本次文档修订保持候选、main、甲乙丙联验的证据边界。GPT 辅助作者自查不构成独立审批。 | [0991825](https://github.com/MilkyChocolate/PlugWorldIM/commit/0991825) 契约定稿，[8d70c3a](https://github.com/MilkyChocolate/PlugWorldIM/commit/8d70c3a) 合并 #85。本页及其他状态修订的提交见当前文档 PR；丁的 main 复测、#11–#15 逐项结单和课程最终交付仍待记录。 |

## 当前边界与下一步

- [同步约定](../../sync.md)与 [WSS 约定](../../wss.md)保留各候选的实际测试版本。[#84](https://github.com/MilkyChocolate/PlugWorldIM/issues/84)、[#87](https://github.com/MilkyChocolate/PlugWorldIM/issues/87)、[#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88) 为甲的客户端或安装版证据；[#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22) 为丙的六服务证据。
- 本次文档修订可用 `git diff --check`、`scripts/verify-bootstrap.ps1` 和 `scripts/test-bootstrap.ps1` 验证。Java 主线回归、独立 Java 21 环境、课程英文报告、全员展示和 ZIP 复现不由本页证明；没有结果时写 NOT_RUN。
- 丁应按 #14、#15、#13、#12、#11 分别核对最终提交、main 复测、Issue 验收项与许可声明，再更新各自结单记录。未来补录真实提示时须注明来源和日期，不补造未保存的原文。
