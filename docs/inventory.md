# PW-01 盘点汇总

**2026-12-13 · [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · BLOCKED**。甲已汇入四人的首轮材料。以本项目 main `a786172` 为准，[#32](https://github.com/MilkyChocolate/PlugWorldIM/pull/32) 的独立 Java 组件和接口说明已合入。鉴权、迁移执行器和撤销发布器分别在其他分支，尚不能从这份主线检出运行全套服务。

## 已收到的证据

| 负责人及目标 | 已核对的交付 | 未完成的工作与验证边界 |
| --- | --- | --- |
| 甲 · `clients/desktop`、`clients/shared/protocol-sdk` | [桌面与 SDK 清单及对接答复](desktop-inventory.md)覆盖依赖、资源、鉴权、回执和分页。已核对丁的 [SDK 问题清单](ding-sdk-review.md) | 仅静态检查。代码与素材分发依据未齐，尚无本项目客户端工程。独立构建、账号隔离、离线重开及安装 NOT_RUN |
| 乙 · [#2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2) Java、Gateway 与鉴权 | [Draft #29](https://github.com/MilkyChocolate/PlugWorldIM/pull/29) 的 `6773683` 整合了已关闭未合并的 #27。乙报告 Java 21、Spring Boot 3.5.16、MyBatis Starter 3.0.5 的 Maven 验证通过 47 项，含最小 Schema 下的 16 项 PostgreSQL 集成 | 甲核对请求与会话字段，未复跑乙的测试。正式库角色、生产撤销写入与消费、容器及 Caddy 链路仍待乙丙丁验证 |
| 丙 · [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 数据、部署与 HTTP | [首轮清单](https://github.com/MilkyChocolate/PlugWorldIM/issues/16#issuecomment-7655461664)、[自查](https://github.com/MilkyChocolate/PlugWorldIM/issues/16#issuecomment-7655473313)与[交接](https://github.com/MilkyChocolate/PlugWorldIM/issues/9#issuecomment-7655611941)已收到。首轮 5 组静态检查，产品测试 0 项。另在 [Draft #31](https://github.com/MilkyChocolate/PlugWorldIM/pull/31) 的 `1abe39c`，丙报告执行器通过 16 项离线、18 项 PostgreSQL 测试 | 甲未复跑 #31。执行器只验证迁移机制。丙仍须提交正式表和权限、空库与带数据升级和回退、六服务及 TLS 实测，并确定好友与群接口及样例 |
| 丁 · [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) 消息、Outbox 与同步 | 甲在 main 复跑 174 项独立检查。[WSS](wss.md)、[同步](sync.md)和[撤销事务](outbox-contract.md)已有约定。[#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12) 的撤销发布器 `df566c7` 另在分支，丁报告 6 项隔离集成测试 | 甲未复跑发布器。丁仍需逐文件核验版权和必要声明。主线有撤销接口，待接入实际事务与发布生命周期。消息持久化、提交后 ACK、分页查询及[集成用例](ding-integration-cases.md)仍待验证 |

### 甲的复测

在 Windows x64、JDK 25.0.2 上运行 `pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1`，退出 0。脚本使用 `javac --release 21`，SyncInput 27、Messages 29、SyncCursor 59、SessionOutbox 19、SyncRequest 40，合计 174 项。此数只计一轮组件断言。JDK 21 运行时、真实数据库、NATS 和客户端联调不在本次复测范围。

## 可以推进的范围和阻塞项

按 [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 的 G0 条件，分项启动看该项所需材料、使用许可和接口确认。全工程的干净构建是 #9 的最终验收项。以下判断不扩大已获授权的范围。

- **可继续**核对本项目已公开的接口、运行独立检查和补齐缺项。丙已获准单独验证的范围限于 [#19](https://github.com/MilkyChocolate/PlugWorldIM/issues/19) 执行器阶段。各分支的现有工作按原任务跟踪。
- **客户端导入仍受阻**。客户端候选材料目前仅获准只读核对。桌面和 SDK 代码、图片及安装包分发的许可和必要声明未逐项确认。丁在 #11 报告的授权不能推及其他组件。
- **正式 SQL 与部署仍受阻**。丙需对齐乙的用户与会话表、只读角色和丁的消息、事件、游标约束，再给出升级与回退证据。乙、丙、丁各自补齐复用或独立开发结论和必要版权声明。
- **好友与群仍受阻**。[丁的事件答复](https://github.com/MilkyChocolate/PlugWorldIM/issues/11#issuecomment-7655217050)要求丙在业务事务内唯一写入好友和群事件。丙需确认各事件的对象、版本递增规则、接收用户和分配游标前的加锁顺序。撤销发布器不能代替业务事件写入。成员快照、用户增量与会话历史需分别验收。

## 接收门槛

逐文件白名单核验，不拷 Git 历史、嵌套仓库、符号链接指向的外部内容、自动化记录、秘密、个人数据库和缓存。记录每项许可证、必要声明、可公开结论及不确定性；未核验不得导入。盘点先列所需改动，再分派，不能代替组员开发。

独立标识覆盖 Java 包/Maven 坐标、产品与应用 ID、凭据命名空间、数据库目录、Compose/镜像名、资源及锁文件引用。主线 Java 组件已使用根包 `io.github.milkychocolate.plugworldim`。桌面标识 `io.github.milkychocolate.plugworldim.desktop` 仍为建议值。

每人提交本项目目标文件、可用/缺失、许可结论、独立构建依赖、真实验证命令/退出码及修复建议。四人确认之后从不含来源文件的干净检出验证构建、测试、部署；通过前不关闭 PW-01、不创建 course-base。

## 后续逐项记录模板

```text
目标组件 / 本项目路径 / 负责人 / 复核者：
工作类别（复用、改造、独立开发、验证）：
公开授权与许可证核验结论 / 必要版权声明：
可用能力 / 缺项 / 外部依赖 / 待确认契约：
本项目提交 / 命令 / 退出码 / 实际测试数 / 脱敏证据：
故障、限制、后续任务及独立性复测：
```
