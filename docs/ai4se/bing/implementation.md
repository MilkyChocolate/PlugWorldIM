# 实现过程证据

整理日期：2026-12-14；负责人：丙（MilkyChocolate）；工具：Codex；各历史轮次模型：未知。AI 回复为本次会话和已发布交付记录的事后摘要。

真实提示片段包括“好，那你就分派任务吧”以及“工作范围、交付与验收 一栏的todo list里，有哪些可以勾选的也记得勾上啊”。负责人选择由主代理管理 Git 和验收，由子代理按 Issue 文件范围实现；以下贡献属于丙负责的阶段，不包含其他成员代码或其自行报告的测试。

## #19：正式迁移与受保护回退

AI 分工与产物：子代理分别处理正式 IM schema 与迁移机制，主代理复核最终组合、同步 main 并验收。实现包括九张业务表、好友有序用户对及唯一私聊约束、消息请求和序号唯一约束、群操作回执；迁移清单固定文件和校验值，拒绝历史漂移，执行具有事务与锁边界，破坏性回退要求显式确认。

真实提交：[40c85a4c760503703035d52c6ee9bb2988fe0df4](https://github.com/MilkyChocolate/PlugWorldIM/commit/40c85a4c760503703035d52c6ee9bb2988fe0df4)，[PR #34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34)。主要文件：`contracts/database/migrations/`、`contracts/database/migrate.py`、`tests/database/`、`scripts/verify-data-migrations.ps1`。

追问与修改：用户要求及时同步组员已合入的工作；主代理按最新正式 Mapper/SQL 检查字段与约束兼容，而不是只按初稿 schema 通过测试就停止。首轮外键负例同时违反 CHECK，修正测试输入以隔离目标约束，保留约束本身。最终 56 项测试通过，但业务锁和成员版本协议留在 #19，未宣称业务已经完成。

## #20：隔离数据库身份

AI 产物：管理员、migrator、Core、Gateway 使用独立身份；管理员预建专用数据库，脚本分离角色初始化与对象授权；拒绝高权限角色、意外成员关系、对象所有者/显式 ACL/默认权限漂移，不接管与约定不符的已有对象。Core 使用必需业务权限，Gateway 仅获鉴权和同步需要的列，不能读取凭据、写入或执行 DDL。

真实提交：[c3563c9a21d8b89ab8e40d988060665c74a0b4f6](https://github.com/MilkyChocolate/PlugWorldIM/commit/c3563c9a21d8b89ab8e40d988060665c74a0b4f6)，[PR #36](https://github.com/MilkyChocolate/PlugWorldIM/pull/36)。主要文件：`contracts/database/roles.sql`、`provision_roles.py`、`roles.env.example`、`tests/database/test_database_permissions_postgres.py`。

主代理修正：要求把系统 ACL、默认权限漂移和新增生产 Outbox SQL 纳入验证；修正测试 SQL 提取器误把 `resultMap` 当成语句的问题，限定实际 SQL 节点。20 项 LOGIN 权限测试证明授权范围；当时实例为 loopback trust，明确保留密码握手 NOT_RUN，没有以 LOGIN 名称冒充 SCRAM 已测。

## #21：容器、迁移门槛与 TLS

AI 产物：定义六个服务及隔离配置，正式 PostgreSQL/NATS/Caddy、一次性 migrate 服务、Core/Gateway 配置与启动依赖；生成本地随机密码，不把凭据写进示例；Caddy 验收通过显式信任生成的本地 CA，未使用跳过 TLS 校验参数。

真实提交：[4fa534f8c5dab14e4619c44ea730efa4da9fcef9](https://github.com/MilkyChocolate/PlugWorldIM/commit/4fa534f8c5dab14e4619c44ea730efa4da9fcef9)，[PR #40](https://github.com/MilkyChocolate/PlugWorldIM/pull/40)。修改限 `deploy/`、`scripts/verify-deploy-config.ps1`、`tests/deploy/test_deploy_config.py` 的 12 个文件，没有代改乙的 Java 装配。

主代理验收要求：迁移以 migrator 运行；失败测试既检查迁移精确退出码，也检查 Core/Gateway 未启动；迁移镜像构建上下文显式允许必要文件。首轮密码测试因 Windows 文本输入增加 CR 而失败，改为 UTF-8 字节传输后全量复测，不放宽认证。

用户取舍：授权先交付通过验证的配置，探针等后续交相关成员接入。7 项验收并不启动真实 Java，完整生产 NATS、HTTPS/WSS 链路留给 #22。当前 #23 尚未实现，不在本记录冒记代码或测试贡献。
