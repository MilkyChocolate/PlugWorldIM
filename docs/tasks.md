# 任务表

2026-12-14 · 甲（nilesthump）继续处理 [PW-01 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9)，已汇总[各模块交付与缺项](inventory.md)，并答复[桌面与 SDK 接口](desktop-inventory.md)。下表按 main `5c54d61` 和同日 GitHub 记录整理。分支测试仅归对应候选，任务是否可实施以实际输入为准。

| 编号 | 标题与范围 | GitHub Issue | 负责人 / 可协助复核者 | 依赖 | 状态 | 最低验收 / 证据 |
| --- | --- | --- | --- | --- | --- | --- |
| PW-00 | 协作入口、模板、基础检查 | [流程 PR #28](https://github.com/MilkyChocolate/PlugWorldIM/pull/28) | 丙（本轮额外承担） / 乙 | 无 | IN_PROGRESS | 初始化已发布，保护与流程修订已合入 `4cb8b5d`。[验证记录](bootstrap-validation.md)，结项由丙确认 |
| PW-01 | 代码、许可、构建依赖与协议清单 | [总任务 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9)、[乙 #2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2)、[丙 #16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16)、[丁 #11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) | 甲 / 全员 | PW-00 | BLOCKED | [PR #10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) 汇总首轮材料，甲已[答复好友和成员事件](desktop-inventory.md)。逐项许可、全员确认及独立构建部署未完成 |
| PW-02 | 数据迁移、PostgreSQL、NATS 与部署 | [#17](https://github.com/MilkyChocolate/PlugWorldIM/issues/17)，#19–#22 | 丙 / 丁 | PW-01 | IN_PROGRESS | [#34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34) 已合入执行器与两版正式迁移。[#36](https://github.com/MilkyChocolate/PlugWorldIM/pull/36) 角色权限与 [#40](https://github.com/MilkyChocolate/PlugWorldIM/pull/40) 基础设施已合入，六服务集成待验 |
| PW-03 | Java 装配、Gateway、CoreAuth 与鉴权 Mapper | [#1](https://github.com/MilkyChocolate/PlugWorldIM/issues/1)，#3–#8 | 乙 / 丙 | PW-01、PW-02 | IN_PROGRESS | [#33](https://github.com/MilkyChocolate/PlugWorldIM/pull/33) 已合入，甲在 `d1f9442` 复测 65 项通过。[#38](https://github.com/MilkyChocolate/PlugWorldIM/pull/38) 候选默认装配 66 项通过，尚未合入此基线 |
| PW-04 | Windows 工作区、SDK 与安装包 | 待授权创建 | 甲 / 乙 | PW-01 | BLOCKED | 许可和工程输入未齐。[本机检查](desktop-inventory.md)尚缺 Node 22 验证和可用的 Rust 工具链。桌面构建、离线、账号隔离、原生能力及安装 NOT_RUN |
| PW-05 | 好友、私聊、群与 HTTP 文档 | [#18](https://github.com/MilkyChocolate/PlugWorldIM/issues/18)，#23–#26 | 丙 / 丁 | PW-02、PW-03 | IN_PROGRESS | [#42](https://github.com/MilkyChocolate/PlugWorldIM/pull/42) 好友事务核心候选通过 24 项专项测试，HTTP、默认入口、群回执及成员权限待验 |
| PW-06 | 消息、Outbox 与 WSS 文档 | [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)、[#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13) | 丁 / 甲 | PW-02、PW-03 | IN_PROGRESS | [#32](https://github.com/MilkyChocolate/PlugWorldIM/pull/32) 及 [#37](https://github.com/MilkyChocolate/PlugWorldIM/pull/37) 已合入请求校验、撤销写入和单批发布。消息写入、ACK 与生产重投待联调 |
| PW-07 | 用户状态与会话增量同步 | [#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) | 丁 / 甲 | PW-05、PW-06 | BLOCKED | 输入与游标组件已合入。权限、连续分页、断线与重连待验 |
| PW-08 | ACK 丢失联调 | [丁 #15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15)，甲客户端待授权创建 | 甲、丁 / 乙、丙 | PW-04、PW-05、PW-06 | BLOCKED | 同一请求在界面、服务、SQL 的关联证据 NOT_RUN |
| PW-09 | Windows 安装版联合验收 | 待授权创建 | 甲 / 全员 | PW-07、PW-08 | TODO | 同提交六项验收、Swagger UI 可用，NOT_RUN |
| PW-10 | 英文报告、20 分钟全员英文展示、ZIP | 待授权创建 | 全员 / 甲汇总 | PW-09 | TODO | 五阶段证据、贡献差异、ZIP 解压复现，NOT_RUN |

任务状态包括 TODO、IN_PROGRESS、IN_REVIEW、BLOCKED 和 DONE。依赖未满足不启动业务实现。可协助复核者不构成合并门槛，跨模块契约仍需相关负责人确认。

本次 #9 仅修改 README.md、docs/tasks.md、docs/teamwork.md、docs/inventory.md、docs/desktop-inventory.md 和 docs/ai4se/README.md。保留各人已有 Issue，新增 Issue 仍须查重并获得授权。盘点答复不启动客户端开发。

[协作流程](teamwork.md)和[工作约定](../AGENTS.md)规定了作者自查、分支同步和 PR 合并条件。PW-00 由丙额外承担，其余分工不变。[初始化复核](bootstrap-audit.md)保留早期快照。

## 已有乙任务索引（只引用）

- [#1 PW-03 总任务](https://github.com/MilkyChocolate/PlugWorldIM/issues/1)
- [#2 PW-01 乙盘点](https://github.com/MilkyChocolate/PlugWorldIM/issues/2)
- [#3 PW-03-A 构建与双角色](https://github.com/MilkyChocolate/PlugWorldIM/issues/3)
- [#4 PW-03-B 数据源/Mapper/事务](https://github.com/MilkyChocolate/PlugWorldIM/issues/4)
- [#5 PW-03-C Gateway 与 WSS](https://github.com/MilkyChocolate/PlugWorldIM/issues/5)
- [#6 PW-03-D 注册/登录/查询](https://github.com/MilkyChocolate/PlugWorldIM/issues/6)
- [#7 PW-03-E 刷新/替换/退出/撤销](https://github.com/MilkyChocolate/PlugWorldIM/issues/7)
- [#8 PW-03-F XML/容器/集成](https://github.com/MilkyChocolate/PlugWorldIM/issues/8)

PW-08 将甲的客户端重试证据与丁的服务端幂等证据关联。PW-01 全员确认并验证后才可标记 course-base；六项验收与交付复核后才可标记 course-v1.0，本轮均不创建。
