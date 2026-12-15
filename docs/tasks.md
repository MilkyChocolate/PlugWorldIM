# 任务表

2026-12-15 · 甲（nilesthump）已完成 [PW-09 安装版验收](acceptance.md)，正在交接 [PW-10 个人材料](ai4se/jia/contribution.md)。表中其他成员负责的条目保留各自交接时的状态，最新进度见对应 Issue。

| 编号 | 标题与范围 | GitHub Issue | 负责人 / 可协助复核者 | 依赖 | 状态 | 最低验收 / 证据 |
| --- | --- | --- | --- | --- | --- | --- |
| PW-00 | 协作入口、模板、基础检查 | [流程 PR #28](https://github.com/MilkyChocolate/PlugWorldIM/pull/28) | 丙（本轮额外承担） / 乙 | 无 | IN_PROGRESS | 初始化已发布，保护与流程修订已合入 `4cb8b5d`。[验证记录](bootstrap-validation.md)，结项由丙确认 |
| PW-01 | 代码、许可、构建依赖与协议清单 | [总任务 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9)、[乙 #2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2)、[丙 #16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16)、[丁 #11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) | 甲 / 全员 | PW-00 | IN_PROGRESS | 甲的 [#9](inventory.md) 已结项，独立构建和六服务验证已回填。各成员的分项仍按各自 Issue 跟踪 |
| PW-02 | 数据迁移、PostgreSQL、NATS 与部署 | [#17](https://github.com/MilkyChocolate/PlugWorldIM/issues/17)，#19–#22 | 丙 / 丁 | PW-01 | IN_PROGRESS | [#34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34) 已合入执行器与两版正式迁移。[#36](https://github.com/MilkyChocolate/PlugWorldIM/pull/36) 角色权限与 [#40](https://github.com/MilkyChocolate/PlugWorldIM/pull/40) 基础设施已合入，六服务集成待验 |
| PW-03 | Java 装配、Gateway、CoreAuth 与鉴权 Mapper | [#1](https://github.com/MilkyChocolate/PlugWorldIM/issues/1)，#3–#8 | 乙 / 丙 | PW-01、PW-02 | IN_PROGRESS | [#33](https://github.com/MilkyChocolate/PlugWorldIM/pull/33) 与 [#38](https://github.com/MilkyChocolate/PlugWorldIM/pull/38) 已合入，默认 Core 装配复测 66 项通过。[#46](https://github.com/MilkyChocolate/PlugWorldIM/pull/46) 已接入撤销调度，容器联调待验 |
| PW-04 | Windows 工作区、SDK 与安装包 | [首阶段 #44](https://github.com/MilkyChocolate/PlugWorldIM/issues/44)、[群聊 #53](https://github.com/MilkyChocolate/PlugWorldIM/issues/53)、[好友 #56](https://github.com/MilkyChocolate/PlugWorldIM/issues/56)、[续期 #65](https://github.com/MilkyChocolate/PlugWorldIM/issues/65)、[原生验收 #72](https://github.com/MilkyChocolate/PlugWorldIM/issues/72)、[群缓存 #81](https://github.com/MilkyChocolate/PlugWorldIM/issues/81) | 甲 / 乙 | PW-01 分项授权 | DONE | [续期保留对话和草稿、好友离线恢复及群聊验证](desktop-inventory.md)。消息与增量同步已在 [PW-09](acceptance.md) 验证 |
| PW-05 | 好友、私聊、群与 HTTP 文档 | [#18](https://github.com/MilkyChocolate/PlugWorldIM/issues/18)，#23–#26 | 丙 / 丁 | PW-02、PW-03 | IN_PROGRESS | [#42](https://github.com/MilkyChocolate/PlugWorldIM/pull/42) 已合入好友事务和 HTTP 契约，[#45](https://github.com/MilkyChocolate/PlugWorldIM/pull/45) 已接入默认路由，群回执及成员权限待验 |
| PW-06 | 消息、Outbox 与 WSS 文档 | [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)、[#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13) | 丁 / 甲 | PW-02、PW-03 | IN_PROGRESS | [#32](https://github.com/MilkyChocolate/PlugWorldIM/pull/32) 及 [#37](https://github.com/MilkyChocolate/PlugWorldIM/pull/37) 已合入请求校验、撤销写入和单批发布。消息写入、ACK 与生产重投待联调 |
| PW-07 | 用户状态与会话增量同步 | [#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) | 丁 / 甲 | PW-05、PW-06 | BLOCKED | 输入与游标组件已合入。权限、连续分页、断线与重连待验 |
| PW-08 | ACK 丢失联调 | [丁 #15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15)、[甲 #68](https://github.com/MilkyChocolate/PlugWorldIM/issues/68)、[自动发布 #75](https://github.com/MilkyChocolate/PlugWorldIM/issues/75) | 甲、丁 / 乙、丙 | PW-04、PW-05、PW-06 | IN_PROGRESS | 已验证[丢失后重试](https://github.com/MilkyChocolate/PlugWorldIM/issues/15#issuecomment-7719471061)与[同连接迟到确认](desktop-inventory.md)。安装版重试与断线补齐见 [AT-04、AT-06](acceptance.md) |
| PW-09 | Windows 安装版联合验收 | [#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88) | 甲 / 全员 | PW-07、PW-08 | DONE | [4348f3c 六场景通过](acceptance.md)，Swagger 四份文档、13 个操作已核对 |
| PW-10 | 英文报告、20 分钟全员英文展示、ZIP | [甲的交接 #91](https://github.com/MilkyChocolate/PlugWorldIM/issues/91) | 全员 / 甲汇总 | PW-09 | IN_PROGRESS | [甲的五阶段证据](ai4se/jia/README.md)和[英文材料](ai4se/jia/contribution.md)。全组报告、全员展示和 ZIP 复现待验 |

任务状态包括 TODO、IN_PROGRESS、IN_REVIEW、BLOCKED 和 DONE。依赖未满足不启动业务实现。可协助复核者不构成合并门槛，跨模块契约仍需相关负责人确认。

[#91](https://github.com/MilkyChocolate/PlugWorldIM/issues/91) 仅汇总甲的贡献与已完成的验收证据。其他成员的个人材料、全组提交和标签均不在本单范围内。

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
