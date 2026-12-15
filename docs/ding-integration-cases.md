# 丁的集成验证清单

更新日期：2026-12-15。

本表保留原始验收用例，并补充最终交付及分层验证结果。

丁的消息、撤销与同步组件测试，以及甲的客户端联验、乙的公共入口验证和丙的六服务验收，分别记录在 [#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12)、[#13](https://github.com/MilkyChocolate/PlugWorldIM/issues/13)、[#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14)、[#15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15) 与 [#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22)。

不同提交、环境及负责人的测试数不能相加或混作同一轮。故障注入仅在隔离数据库、测试账号与可控 NATS 环境执行，不对真实数据注入。

## 最终验证状态

| 验证组 | 已有证据 | 状态与限制 |
| --- | --- | --- |
| 撤销写入、发布与恢复 | 丁在 `32f92a7` 复测真实 PostgreSQL/NATS 9/9；丙 #22 六服务部署8/8，覆盖自动发布、断线补发和停止/重建 | #12 已关闭；未单独取得证据的重复消费故障路径不扩大为已通过 |
| 消息事务、幂等与 WSS | #61 完整 Java 254/254，最终候选16/16；默认 Core/Gateway、真实 PostgreSQL/NATS 及 WebSocket 验证；#87 安装版发送侧原请求重试 | #13 已关闭；成员退出与发送竞态、broker 恢复瞬间 Gateway 推送的独立专项仍为 NOT_RUN |
| 用户及会话同步 | #14 候选阶段累计38/38；#84 跨页与断线联验；#88 首次入群安装版补验 | #14 已关闭；main `8d70c3a` Java CI 279/279。明确失权、离线撤权及自动复权不属于本期验收 |
| 丢 ACK 联合场景 | #75 同请求重试；#84 跨连接历史归并；#87 安装版原请求重试；#88 正式 AT-04 | #15 已关闭；重复请求、持久化记录及界面归并均有实际证据 |

## 原始集成用例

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

以上为原始测试设计，不将用例存在等同于每项独立实测通过。

## 主线自动化验证

#85 最终候选 `0991825` 已合入 main `8d70c3a`，两者文件树一致。

- 最终候选 Java CI 279/279，Bootstrap 通过。
- main Java CI 第三次运行26套279/279，失败、错误、跳过均为0。
- main Bootstrap 通过。
- 前两次 Maven 下载 HTTP 429 未进入测试，第三次运行成功，基础设施阻塞解除。
- 丁未针对最终合并提交另行完成一轮本机完整 Java verify，不把 CI 结果记为丁本机复测。

验证证据：

- [最终候选 CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49553781121)
- [main Java CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49556923975/job/152593652678)
- [main Bootstrap](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49556924001)

乙的 [#90](https://github.com/MilkyChocolate/PlugWorldIM/pull/90) 已合入 main `9031595`，SyncPostgresTest、core.im.SyncPagesTest 两项必查报告配置已交付。乙侧专项19/19及报告缺失拒绝验证通过，合并后 main Java CI 与 Bootstrap 均通过。

## Windows 安装版正式验收

甲在 [#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518) 记录 main `4348f3c` 的实际 Windows NSIS 安装版正式验收。

使用真实 WebView2 WSS、原生 HTTPS、Caddy、Core/Gateway、PostgreSQL、NATS 及 SQLite，不使用浏览器桥替代安装版。

| 验收项 | 实测结论 |
| --- | --- |
| AT-01 非成员权限 | HTTP/WSS 拒绝，成员、消息、事件及序号无非预期变化 |
| AT-02 消息收发 | 私聊唯一，群聊消息顺序及发送人正确 |
| AT-03 离线历史与账号隔离 | 离线历史可读，其他账号不可读取无权历史 |
| AT-04 丢 ACK 与原请求重试 | 回执一致，消息、事件、界面记录及对端历史均无重复 |
| AT-05 事务回滚 | Outbox 写入失败时无成功 ACK，消息和序号不推进 |
| AT-06 断线补齐 | 离线新增三条消息按连续序号恢复，多次同步无重复 |

AT-01 至 AT-06 均通过，对应脚本退出码均为0。

同提交另有客户端102项、Java专项31项通过；四份 Swagger 文档及13个方法和路径验证通过。

HTTP 集成选中8项通过，HTTP 06 未运行，不能将其与已经通过的 AT-06 混淆。

全部结果属于甲的独立正式验收，不计为丁本机测试。#88 的最终结项及交付材料由甲维护。

## 验证记录要求

每例保留实际项目提交、隔离环境、命令、退出码、测试数及脱敏的前后数据库断言。

故障路径应先证明故障确实发生，再恢复环境并复测。未取得独立证据的测试标为 NOT_RUN，不以其他测试通过推定结果。

#12 至 #15 已按各自本期范围结项。后续协议扩展、课程复现及必要的跨模块问题修复另行跟踪。