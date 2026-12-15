# 丁的 SDK 对接核对

更新日期：2026-12-15。

初始阶段已只读核对甲的 [PR #10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) 说明和桌面/SDK 盘点，关联 [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11)。

初始核对属于技术接口确认，不构成 GitHub 独立批准，也不能用早期 NOT_RUN 否定后续实测。

目前 #11 已关闭，后续消息事务、增量同步及 ACK 联合验收分别由 #13、#14、#15 完成交付。

## 接口对接与落实

| 甲的关注点 | 丁的实现与验证 |
| --- | --- |
| requestId 关联发送和 ACK；提交后成功 ACK | Messages 校验 requestId；[WSS 说明](wss.md)明确提交后 ACK 和重试返回首次结果；#61 已完成真实事务及网络验证 |
| 重试与幂等作用域 | 按会话/requestId 查首次结果，并核对发送者和内容。甲重试保留原 requestId；#75、#87、#88 已验证实际重试与归并 |
| 每页最多100，失败页不推进进度 | SyncRequest 在转换前封顶 limit；#85 完成真实分页；#84 验证客户端本地事务及第二页失败后的恢复 |
| 游标、空页、重复和缺口 | [同步约定](sync.md)明确空页保留游标、非空页返回最后游标、会话序号连续及 hasMore 终止规则 |
| 未知错误显式上报 | 仅专用输入异常映射规范错误；未知服务异常不得伪装为成功空页；乙在 #14 完成真实 HTTP 错误传播专项 |
| 成员事件与快照 | membership.changed 的 subjectId 为 conversationId，平级 userId 为受影响成员；按成员独立版本恢复快照，丙负责业务事件唯一写入 |

## 最终 SDK 契约

甲已确认：

- SDK 将用户游标视为不透明字符串，原样保存，不自行构造或解析。
- 保留大整数序号的精度。
- 用户事件白名单为好友、会话及成员事件。
- 用户页与会话页分别维护同步进度。
- 分页响应 requestId 必须对应本次查询请求。
- 历史消息的原始 requestId 不被查询 requestId 覆盖。
- 整页数据和连续进度同一 SQLite 事务提交，失败同时回滚。
- ACK 丢失后重试保留原 requestId。
- 当前 sync 1.0 不增加未确认字段，不通过普通403、503或快照缺项推定永久失权。

明确失权、离线撤权、独立成员移除及自动复权不属于本期实现范围。

## 分层验证证据

### SDK 与 SQLite

[#83](https://github.com/MilkyChocolate/PlugWorldIM/issues/83) 提供甲的 SDK、签名游标、大整数精度及本地原子分页验证。

Node 多进程验证共228项断言通过，包含游标原样保存、跨账号拒绝及 SQLite 事务处理。

### 真实服务与桌面构建

[#84](https://github.com/MilkyChocolate/PlugWorldIM/issues/84) 在 #85 候选 `3dce092` 和桌面 main `06f593c` 上验证：

- 真实 Caddy HTTPS/WSS、Gateway/Core、PostgreSQL、NATS 与文件 SQLite。
- 跨连接完全丢 ACK 后，通过历史同步恢复原消息且无需重发。
- 101条消息100+1分页。
- 第二页 SQLite 写入失败后从连续位置100恢复。
- 两端各101条消息，无重复。
- PostgreSQL 101条消息及101条已发布关联事件，next_seq=102。
- 首次入群前拒绝读取，入群后补齐完整历史。

该验证使用 Windows Edge 桌面构建及临时 IPC 桥，不计为真实 NSIS 安装版验收。

### 安装版阶段验收

[#87](https://github.com/MilkyChocolate/PlugWorldIM/issues/87) 在候选 `2ab7c09` 的真实 Windows NSIS 安装版中验证首次成功 ACK 丢失后的原请求 Retry。

两次 committed ACK 的消息 ID、序号及创建时间一致；SQLite 连续位置由6推进至7；消息、关联已发布事件及界面记录均无重复。

[#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88) 另有同候选首次入群安装版补验，确认入群前本地隔离、加入后历史补齐及重复同步去重，不推断自动复权已实现。

### 正式安装版验收

甲已在 [main 4348f3c 正式验收](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518) 完成真实 Windows NSIS 安装版 AT-01 至 AT-06。

验证覆盖成员授权、私聊及群聊收发、离线账号隔离、原请求重试、事务回滚与断线补齐。

对应脚本均退出0。另有客户端102项、Java专项31项及四份 Swagger 文档验证通过。

上述结果属于甲侧独立验证，不计为丁本机测试。所有结果保留实际提交和验证范围。

## 结项说明

初始盘点未发现高层行为与丁的接口约定相冲突。PR #10 本身只有文档，不能证明客户端实际行为；后续 SDK、SQLite、真实服务及安装版联验已补充实际证据。

#11、#13、#14、#15 已关闭。

丁侧正式同步契约由 #85 合入 main `8d70c3a`，最终候选及主线 Java CI 均为279/279，Bootstrap 通过。

丙的 #89 已完成同步 OpenAPI 与 Swagger 接入，乙的 #90 已完成同步测试必查报告配置合入。

本页不代替最终课程制品检查、许可核对或后续协议扩展验收。未取得独立证据的场景继续保留实际验证限制。