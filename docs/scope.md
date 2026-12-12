# 范围与已核实状态

产品目标为 Windows 账号、好友、文本私聊与群聊、按账号隔离的离线历史、重连补齐，以及主题、语言、托盘、通知与快捷键。排除业务插件、市场、AI 聊天占位功能、其他客户端/服务端语言、音视频和大规模压测。

## 方案约束（尚未成为实现）

客户端 Tauri 2、React、TypeScript、Rust SQLx SQLite，刷新凭据进入 Windows 安全存储。服务端 Java 21、Spring Boot 3.5、Spring MVC/WebSocket、MyBatis Starter 3.0.5、PostgreSQL 16、NATS、Caddy。具体依赖补丁版由实际解析和测试确认。

部署链路：Windows → HTTPS/WSS Caddy → Gateway → Core → PostgreSQL；Core 的 Outbox → NATS → Gateway。六个基础服务名为 postgres、nats、migrate、core、gateway、caddy。一个 Java JAR 提供 gateway/core 两种隔离角色；业务 SQL 放入 Mapper/XML，共用 Spring 事务数据源。

默认入口 https://localhost:8443 和 wss://localhost:8443/v1/ws。WSS 通过 auth.bind/auth.ack 绑定，URL 不带凭据。消息事务包含序号、消息与事件，提交后 ACK；同请求返回首次结果、冲突明确拒绝。两种 HTTPS 增量同步每页最多 100 条，本地数据与连续进度原子提交。

## 实际清单与许可

2026-12-12 初检：仓库工作树无产品文件、无本地提交；远端引用查询成功且无分支/标签。已核实材料仅为本轮协作文档、模板、检查脚本及 CI 定义。产品模块、协议、迁移、图标字体、锁文件、测试与安装包均尚未接收或验证，不将背景中的可复用能力记为已有代码。

已配置本地只读迁移来源 Markdown 入口。来源入口存在不代表源码已获取、授权与许可已核验。公开分发条件目前 UNKNOWN，未添加推定的开源许可证。逐文件核验版权及必要声明；如保密要求与披露义务冲突，阻塞相关材料，不擅自删除署名。

待补能力及责任见 [盘点清单](inventory.md)；任务见 [任务表](tasks.md)。产品目录只在代码或有效契约到位时创建。产品必须在不含本地来源文件的干净检出中独立构建、测试和部署。
