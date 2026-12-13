# PW-01 盘点汇总

**2026-12-13 · [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · BLOCKED**。甲已汇入四人的首轮材料。main `d1f9442` 包含 Java 鉴权服务、两版正式迁移、会话撤销写入器与单批发布组件。完整服务、桌面和安装包尚不能独立部署。

## 已收到的证据

| 负责人及目标 | 已核对的交付 | 未完成的工作与验证边界 |
| --- | --- | --- |
| 甲 · `clients/desktop`、`clients/shared/protocol-sdk` | [桌面与 SDK 清单及对接答复](desktop-inventory.md)覆盖依赖、资源、鉴权、回执和分页。已核对丁的 [SDK 问题清单](ding-sdk-review.md) | 候选材料仅静态核对。代码与素材分发依据未齐，尚无本项目客户端工程。独立构建、账号隔离、离线重开及安装 NOT_RUN |
| 乙 · [#2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2) Java、Gateway 与鉴权 | [#33](https://github.com/MilkyChocolate/PlugWorldIM/pull/33) 已合入。甲在隔离环境核对到期、重连、登录替换和退出。乙在 [#38](https://github.com/MilkyChocolate/PlugWorldIM/pull/38) 的 `b2f4566` 报告默认 Core 接入写入器后 66 项通过 | #38 尚未合入本次基线。甲验证时显式加载写入器。正式库角色、生产调度、容器及 Caddy 链路仍待联调 |
| 丙 · [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 数据、部署与 HTTP | [#34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34) 已合入两版九表迁移和执行器。丙在 `40c85a4` [复测](https://github.com/MilkyChocolate/PlugWorldIM/issues/19#issuecomment-7672161830) 16 项离线、18 项 PostgreSQL 机制、22 项正式 Schema 测试通过，覆盖重入、升级和受控回退。[Draft #36](https://github.com/MilkyChocolate/PlugWorldIM/pull/36) 另报告 19 项权限测试通过 | 甲用正式 DDL 复测鉴权，未复跑迁移执行器或 #36。生产权限、六服务和 TLS 未验。好友与群接口及样例待确认 |
| 丁 · [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) 消息、Outbox 与同步 | [#37](https://github.com/MilkyChocolate/PlugWorldIM/pull/37) 合入[会话撤销事务写入与单批发布](outbox-contract.md)。丁另报告 6 项独立 PostgreSQL/NATS 测试。甲已复测主线 Maven 和独立组件 | 甲未复跑独立 NATS 测试。生产连接、周期调度和 Gateway 消费未接通。消息持久化、提交后 ACK、分页查询及[集成用例](ding-integration-cases.md)仍待验证 |

### 甲的复测

甲在 Windows x64 上从无本地迁移输入的干净检出复测，核对提交及工作区。以下命令最终均退出 0。重复运行不累计计数。

- `mvn.cmd -B -o -ntp -f backend/java/pom.xml clean verify` 使用 Maven 3.9.15、JDK 21.0.13.1 和已缓存依赖。`d1f9442` 的 65 项测试全部通过，失败、错误、跳过均为 0。包含 5 项正式 DDL 下的鉴权与撤销测试。此前 `6df876f` 在 JDK 25.0.2、21.0.13.1 均通过当时的 48 项。
- [临时 Java 客户端](desktop-inventory.md)的 12 项会话断言通过。通过回环 HTTP/WS 验证正式 DDL 和真实写入器下的 `REPLACED`、`LOGOUT`，未使用生产数据库，未验证 NATS、Windows 客户端或 TLS。
- `pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1` 使用 `javac --release 21`，SyncInput 27、Messages 29、SyncCursor 59、SessionOutbox 19、SyncRequest 40，共 174 项断言。Maven 的 DingComponentsTest 也覆盖这些组件，两组数字不相加。

## 可以推进的范围和阻塞项

按 [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 的 G0 条件，分项启动看该项所需材料、使用许可和接口确认。全工程的干净构建是 #9 的最终验收项。以下判断不扩大已获授权的范围。

- **可继续**核对公开接口、运行独立检查和补齐缺项。各分支的现有工作按原任务跟踪。
- **客户端导入仍受阻**。客户端候选材料目前仅获准只读核对。桌面和 SDK 代码、图片及安装包分发的许可和必要声明未逐项确认。丁在 #11 报告的授权不能推及其他组件。
- **正式库集成与部署仍受阻**。[#19](https://github.com/MilkyChocolate/PlugWorldIM/issues/19) 已给出两版迁移。登录与退出事务的加锁顺序仍需乙丙丁对齐并做并发验证。#34 报告的是静态风险，尚未复现死锁。各方还需核验正式角色、整套部署、复用或独立开发结论及必要声明。
- **好友与群仍受阻**。[#23](https://github.com/MilkyChocolate/PlugWorldIM/issues/23#issuecomment-7670947539) 确认丙在业务事务内唯一写入事件，丁消费。待确认事件对象、版本、接收范围、锁序以及[成员标识与版本的对应关系](desktop-inventory.md)。成员快照、用户增量与会话历史需分别验收。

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
