# 丙：建群与创建回执的 AI4SE 记录

日期：2026-12-14。任务：[PW-05-B #24](https://github.com/MilkyChocolate/PlugWorldIM/issues/24)。负责人：丙（MilkyChocolate）；执行代理：`/root/issue24_groups`，主代理负责 Git、公开交接与独立复验。模型未逐轮核验，不推断具体型号。本文记录实际协作证据，不替代 Issue 中的认领、依赖与验收清单。

## 需求与开工依据

负责人要求继续工作，从远端最新版本开始派发，并同步维护 AI4SE。主代理核对干净工作区及 origin/main `935461f42d1be5432f41f8a722dfdc466e2eb738`；该版本包含好友实现、默认好友入口及生产 NATS 基础接线。沿用既定 PW-05 工作分支，以快进方式更新，避免增加已经不需要的本地分支。没有在 main 上编写实现。

成员事件字段此前阻塞建群。丁在 [#24 的明确回复](https://github.com/MilkyChocolate/PlugWorldIM/issues/24#issuecomment-7692326933)接受 subjectId 为会话、payload.userId 为受影响成员，用户同步输出 events[i].userId；缺字段或非法值整页失败、不推进游标。甲已确认成员对象版本键和失败恢复。此处取得的是协议确认，不是同步实现或客户端联调完成。

## 实际派发与设计取舍

主代理先要求子代理只读研究现有正式 Schema、鉴权、好友与事务，再报告方案；冻结范围并在 #24 登记认领后才放行。派发摘要：

> 只实现建群、初始成员和首次创建回执，以及本模块 HTTP、OpenAPI、真实 PostgreSQL/HTTP 测试和验证入口。actor 来自真实鉴权；先按数据库 UUID 顺序锁 users，再复验身份。群、成员、回执和用户事件共同提交，任何插入或提交失败均不得返回成功。同键重放返回首次持久结果，不根据后来成员快照重构。

执行范围为九份本模块文件；个人 AI4SE 记录及索引由主代理另维护。公共 Core/Gateway、构建依赖、正式迁移、角色与其他模块均不在本次编辑范围。加人和成员快照仍由 #25 顺序交付，不把当前阶段扩展为整条同步实现。

AI 建议以 (actor, requestId) 查找创建回执，先对原始 1–100 个目标做验证，再按 PostgreSQL 一致的 UUID 顺序去重。当前身份及好友授权在重放时也复查；成功和重放均返回 201，结果保持首次 conversationId、addedMemberUserIds、createdAt。同键不同规范目标为 GROUP_REQUEST_CONFLICT；已存在创建身份却缺可靠回执时明确失败，禁止猜测或修补。这些是主代理核对既有契约后采用的技术判断，不虚构负责人的逐项批准。

初始成员收到会话通知和明确携带受影响 userId 的成员通知；revision 读取持久对象，重放不增加事件。不写数据库契约未支持的群 Outbox，不引入范围外绑定。SQL 放在 Mapper XML，UUID 数组仍参数绑定；数据库异常显式传播。

## 实现中的主代理反馈

执行代理先交付 Groups、GroupMapper/XML，主代理提前读审用户锁、当前授权、回执验证、参数绑定和事件写入。随后在 HTTP 初稿中发现 `MediaType.isCompatibleWith` 会接受通配媒体类型，要求精确限制 application/json 并增加真实反例；UUID 输入按完整格式接受大小写并规范化，避免与已有好友接口产生无依据差异。另要求实际注入延迟到提交阶段的失败，不能仅凭普通 INSERT 故障就宣称提交错误已覆盖。

上述反馈发生在完整测试前，不记为已复现的产品测试失败。修改和复验结果需在实际发生后记录。

## 验证边界与后续结果

执行代理首次普通沙箱 Maven 因父 POM/缓存权限失败，实际执行 0 测试；提权后专项 67 项通过。补充本地 OpenAPI 字段核对及 C 未入群断言后，最终 verify-group-create.ps1 再次退出 0：PostgreSQL 25、HTTP 42，失败/错误/跳过均 0。未发生编译或业务断言失败。环境为 JDK 25.0.5（release 21）、Maven 3.9.9、Python 3.10.9、隔离 PostgreSQL 16；使用正式迁移与真实 Core LOGIN。

负责人要求首笔提交后先同步最新 main、处理冲突及复测，暂缓 Draft PR。主代理独立复验尚未执行，后续只按实际结果补录。成功重试测试模拟提交后未使用首次响应再重试，并未注入真实网络丢包；另有延迟约束触发器在真实 COMMIT 阶段失败验证回滚。

首笔实现提交后，主代理 fetch 发现甲的 PR #47 已合入 main `52b435a`，主要新增桌面、协议 SDK 和本地资源。个人分支 rebase 成功，无冲突，产品提交变为 `cb5b86243e605a83a586a1ab35c75a5cc3845122`。读审新 SDK 的 `/v1/groups`、201 状态、四个回执字段及排序规则，与本次创建接口一致；这属于静态兼容检查，不代表桌面联调。主代理随后在该候选执行完整 Java `mvn -B -f backend/java/pom.xml clean verify`，退出 0、BUILD SUCCESS：185 项，失败/错误/跳过均 0，包含建群 PostgreSQL 25、HTTP 42，不与子代理专项重复相加。命令使用本机 Maven 完整路径，设置 PWIM_GROUP_PSQL、PWIM_SOCIAL_PSQL 指向 PostgreSQL 16 客户端，PWIM_GROUP_PYTHON=python。verify-bootstrap 及 test-bootstrap 的 15 项隔离检查均退出 0。

默认 Maven 测试未执行 NatsRevocationIT；建群默认 Core/Gateway 入口、HTTPS、桌面及同步消费联调均 NOT_RUN。后续只补验证记录与索引，不改变已测产品代码；本轮不创建 PR、不合并或关闭 #24。

预定验证使用独立 PostgreSQL 16 集群、本项目正式角色配置与迁移、真实受限 Core LOGIN，以及生产 MyBatis XML/AuthService/TransactionTemplate。HTTP 使用显式测试装配，不冒充默认 Core/Gateway、HTTPS、完整部署或实际同步消费已完成。故障仅在隔离临时集群注入，回退不自动删除业务数据。
