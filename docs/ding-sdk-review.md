# 丁的 SDK 对接核对

已只读核对甲的 [PR #10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) 说明和桌面/SDK 盘点，关联 [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11)。本记录是技术对接检查，不是 GitHub 批准，不代表 SDK 已独立构建或产品验收通过。

| 甲的关注点 | 丁的落实与待确认项 |
| --- | --- |
| requestId 关联发送和 ACK；提交后成功 ACK | Messages 已校验 requestId；[WSS 说明](wss.md)明确提交后 ACK 和重试返回首次结果。实际事务/网络 NOT_RUN |
| 重试与幂等作用域 | 按会话/requestId 查首次结果，并核对发送者和内容。甲重试须保留原 requestId；并发与冲突联调在 #13/#15 |
| 每页最多 100，失败页不推进进度 | SyncRequest 在转换前封顶 limit；完整分页与本地事务由服务/客户端接线验证 |
| 游标、空页、重复和缺口 | [同步约定](sync.md)明确空页保留游标、非空页返回最后游标、会话序号连续、hasMore 终止规则 |
| 未知错误显式上报 | 仅专用输入异常映射规范错误；未知服务异常不得伪装为成功空页 |

需甲确认：SDK 将用户游标视为不透明字符串，支持项目签名域；保留大序号的精度；事件白名单裁剪为好友/会话/成员；用户页与会话页分别处理进度；分页响应 requestId 必须对应本次请求。

当前未发现盘点所述高层行为与丁的约定相冲突，但 PR #10 本身只有文档，不足以证明客户端实际行为。SDK 编译、桌面接线、SQLite 原子提交及端到端测试均 NOT_RUN。不能据此关闭 #11 或代替甲确认接口。
