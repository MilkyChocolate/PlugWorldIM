# 丁的集成验证清单

本表保留原始验收用例。已有阶段性验证并非“全部 NOT_RUN”：丁的消息、撤销与同步组件测试，以及甲的客户端联验和丙的六服务验收，分别记录在 [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)、[#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13)、[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14)、[#15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15) 与 [#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22)。它们的提交、环境和测试数不能相加或混作同一轮。故障注入仅在隔离数据库、测试账号与可控 NATS 环境执行，不对真实数据注入。

| 验证组 | 已有证据 | 尚需核对或补验 |
| --- | --- | --- |
| 撤销写入、发布与恢复 | #12 的正式 DDL、PostgreSQL/NATS 隔离测试；#22 的生产自动发布、NATS 断线补发和停止/重建 | 丁核对 #12 原清单及 main 复核；未见证据的重复消费故障路径标 NOT_RUN |
| 消息事务、幂等与 WSS | #13 的真实 PostgreSQL 事务、默认 Core/Gateway WebSocket 与消息发布测试；[#87](https://github.com/MilkyChocolate/PlugWorldIM/issues/87) 的安装版发送侧丢 ACK 重试 | 丁核对 #13 最终清单；成员退出与发送竞态及 broker 恢复瞬间推送尚无本页证据 |
| 用户及会话同步 | #14 的候选 38/38、[#84](https://github.com/MilkyChocolate/PlugWorldIM/issues/84) 的跨页与断线联验、[#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88) 的首次入群安装版补验 | main `8d70c3a` 的丁侧复测待记录；自动复权及离线撤权不属于本期验收 |
| 丢 ACK 联合场景 | #15 的同请求重试与跨连接历史归并；#87 的安装版原请求重试 | 汇总各方实际版本和环境，main 复核后收口 #15 |

| 用例 | 操作与故障点 | 必须观察的结果 |
| --- | --- | --- |
| 撤销正常提交 | 在同一事务更新会话，写 Outbox 与用户事件 | 三项提交同时可见，旧会话不能再执行业务 |
| 撤销首次插入失败 | 使 Outbox 插入失败 | 会话变更回滚，用户事件不存在，接口失败 |
| 撤销第二次插入失败 | Outbox 插入后使用户事件插入失败 | 会话与 Outbox 均回滚，不发成功响应 |
| 事务外调用 | 不开事务调用撤销写入实现 | 明确拒绝，无数据库写入 |
| 发布超时与恢复 | 阻断 NATS flush，再恢复连接 | published_at 不提前更新；恢复后可重试；允许重复通知 |
| 发布后提交失败 | NATS 成功后令数据库标记事务失败 | 事件仍待发布，重复通知不会恢复失效会话或产生重复 UI 消息 |
| 并行发布 | 两个 worker 同时领取 | SKIP LOCKED 不争用同一行；退出时无任务泄漏 |
| 同请求重试 | 首次成功后重复同 requestId 和内容 | 同 messageId/seq/createdAt，消息和持久事件各一条 |
| 同请求冲突 | 相同会话/requestId，更换内容或发送者 | 冲突拒绝，原消息不变；测试账号须具备会话访问权 |
| 提交后 ACK 丢失 | 提交后阻断 ACK，客户端超时重发 | 使用原 requestId；首次结果返回，界面/消息/事件不重复 |
| 消息事件写入失败 | 消息写入后、Outbox 写入时故障 | 消息与序号全部回滚，没有成功 ACK |
| 同步权限 | 非成员/已退出成员请求会话页 | 403；即使 afterSeq 极大也必须先验证权限 |
| 同步连续性 | 读取已提交消息，注入缺口或损坏记录 | 明确失败，无伪空页，不推进客户端进度 |
| 用户并发提交 | 较早事件延后提交，同时读取分页 | 不跳过晚提交事件，游标表示稳定已提交前缀 |
| 客户端原子保存 | 保存页数据后、保存进度前使本地事务失败 | 页数据和进度均回滚；重试后不重复 |
| 重连补齐 | 离线期间产生三条消息，再重连重复拉取 | 连续补齐三条，无重复；空页 hasMore=false |

每例记录本项目提交、隔离环境、实际命令、退出码、测试数及脱敏的前后数据库断言。失败路径须先验证失败确实发生，再恢复并复测。上述分层证据不自动关闭 #12–#15；丁须逐 Issue 核对验收清单，并把缺少的实测明确标为 NOT_RUN。
