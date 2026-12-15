# 丁的 SDK 对接核对

已只读核对甲的 [PR #10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) 说明和桌面/SDK 盘点，关联 [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11)。下表是当时的技术对接快照，不是 GitHub 批准，也不能用早期 NOT_RUN 否定后续实测。甲的签名游标、64 位持久化和原子分页证据见 [#83](https://github.com/MilkyChocolate/PlugWorldIM/issues/83)，真实断线补齐见 [#84](https://github.com/MilkyChocolate/PlugWorldIM/issues/84)，安装版原请求重试见 [#87](https://github.com/MilkyChocolate/PlugWorldIM/issues/87)；各项测试归甲，不计作丁独立验证。丁的 #11 仍需按实际交付核对许可和必要声明。

| 甲的关注点 | 丁的落实与待确认项 |
| --- | --- |
| requestId 关联发送和 ACK；提交后成功 ACK | Messages 已校验 requestId；[WSS 说明](wss.md)明确提交后 ACK 和重试返回首次结果。实际事务/网络 NOT_RUN |
| 重试与幂等作用域 | 按会话/requestId 查首次结果，并核对发送者和内容。甲重试须保留原 requestId；并发与冲突联调在 #13/#15 |
| 每页最多 100，失败页不推进进度 | SyncRequest 在转换前封顶 limit；完整分页与本地事务由服务/客户端接线验证 |
| 游标、空页、重复和缺口 | [同步约定](sync.md)明确空页保留游标、非空页返回最后游标、会话序号连续、hasMore 终止规则 |
| 未知错误显式上报 | 仅专用输入异常映射规范错误；未知服务异常不得伪装为成功空页 |

需甲确认：SDK 将用户游标视为不透明字符串，支持项目签名域；保留大序号的精度；事件白名单裁剪为好友/会话/成员；用户页与会话页分别处理进度；分页响应 requestId 必须对应本次请求。

盘点当时未发现高层行为与丁的约定相冲突；PR #10 本身只有文档，不能证明客户端实际行为。后来甲已另行提供 SDK、SQLite 原子提交与真实服务联验的分层证据，见文首 Issue；这不自动关闭 #11，也不代替丁核对其负责的输入与许可边界。
