# 丁：消息、Outbox 与同步盘点

初始盘点日期：2026-12-12。

执行者：丁（crimelody）。

初始盘点阶段的甲侧独立评审未运行，不将后续 GPT 辅助自查表述为独立审批。

## 最终状态更新（2026-12-15）

本记录对应 PW-01 的丁侧职责。

[#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) 已完成需求盘点、基础契约及 SDK 对接并关闭。

基础组件由 #32 合入 main `a786172`，随后通过 #37、#51、#61、#85 交付真实撤销事务、自动发布、消息事务及增量同步。

对应的 #12、#13、#14、#15 均已按本期职责范围关闭。

main `8d70c3a` Java CI 279/279通过，Bootstrap 通过。甲在 main `4348f3c` 完成正式 Windows 安装版 AT-01 至 AT-06 联合验收。

当前制品、交付和验证见：

- [开发交接](ding-development.md)
- [集成验证清单](ding-integration-cases.md)
- [同步约定](sync.md)
- [WSS 约定](wss.md)
- [SDK 对接核对](ding-sdk-review.md)
- [丁的 AI4SE 五阶段证据](ai4se/ding/README.md)

本盘点不代替全组最终课程交付、第三方依赖许可核对及实际制品检查。版权和许可声明以仓库真实依赖及制品记录为准。

以下为初始盘点的历史内容，其中缺项、BLOCKED 与 NOT_RUN 不代表当前状态。

## 实际检查

本清单明确消息发送、同步分页与 Outbox 的职责和事务边界。初始盘点阶段已加入独立的 SyncInput 数值规范化组件。

| 目标组件 | 目标能力 | 实现要求与待核实内容 |
| --- | --- | --- |
| Messages | 文本输入校验、成员检查、会话序号锁、请求重试返回首次结果、冲突拒绝、消息与事件写入 | SQL 使用 MyBatis Mapper/XML；不包含插件功能；会话检查与提交后 ACK 由乙的调用入口接线 |
| SessionOutbox | 锁定待发布事件、会话撤销及消息分发、flush 后标记发布、超时回滚 | 使用统一 Spring 数据源与事务；SQL 使用 Mapper/XML；核实后台线程异常可见性和关闭行为；不能声称恰好一次投递 |
| SyncInput | 流式数字规范化、缓冲区大小限制、保留整数/非整数判定 | 独立验证指数、超长数字、负数、非法 JSON 和输入大小边界；缓冲区限制不等于总读取量限制 |
| Sync | 用户绑定签名游标、用户事件分页、成员鉴权、连续会话序号检查、每页最多100项 | SQL 使用 Mapper/XML；不包含插件事件；与丙核对事件种类及写入契约；与乙核对签名密钥及会话校验接口 |
| WSS 契约 | message.send / message.ack / message.created；成功 ACK 表示 committed | 用实际事务回滚测试证明提交前不会发成功 ACK；由甲/乙确认信封、错误码及 Gateway 路由 |

消息事务需要调用方提供，不能将发送方法返回 ACK 对象等同于 ACK 已在提交后写入网络。

Outbox 发布与数据库提交之间可能发生失败，消费者需要容忍重复事件。

## 初始盘点的依赖

盘点当时，仓库尚未具备 Java 构建入口、消息事务或同步路由。

- 乙：Java 21 / Maven / Spring / MyBatis 装配，共享异常类型，鉴权会话检查，事务管理器，Gateway 与 Core 接线。
- 丙：users、conversations、conversation_members、messages、outbox_events、user_sync_events 的字段、约束、锁顺序及迁移；好友、群和用户同步事件生成。
- 甲：客户端请求 ID 生命周期、ACK 重试、事件去重及同步进度原子提交。

接线和共享文件变更由对应负责人配合。

上述依赖已随项目后续 PR 推进完成本期交付，实际验证范围见对应 Issue。

## 初始验证状态

初始阶段 SyncInput 的21项独立检查通过。

当时完整产品构建、数据库事务、NATS 故障恢复与端到端联调均为 NOT_RUN，集成实现因 PW-02/PW-03 等依赖未到位而处于 BLOCKED。

后续基础组件检查增加至174项，实际业务实现及联合验收结果见文首最终状态更新。