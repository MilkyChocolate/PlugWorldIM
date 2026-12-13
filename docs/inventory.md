# PW-01 盘点汇总

**2026-12-13 · [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · BLOCKED**。甲已汇入四人的首轮材料。main `6df876f` 包含 [#32](https://github.com/MilkyChocolate/PlugWorldIM/pull/32) 的独立组件和 [#33](https://github.com/MilkyChocolate/PlugWorldIM/pull/33) 的鉴权服务。正式迁移、生产撤销发布器仍在分支，完整产品尚不能独立部署。

## 已收到的证据

| 负责人及目标 | 已核对的交付 | 未完成的工作与验证边界 |
| --- | --- | --- |
| 甲 · `clients/desktop`、`clients/shared/protocol-sdk` | [桌面与 SDK 清单及对接答复](desktop-inventory.md)覆盖依赖、资源、鉴权、回执和分页。已核对丁的 [SDK 问题清单](ding-sdk-review.md) | 候选材料仅静态核对。代码与素材分发依据未齐，尚无本项目客户端工程。独立构建、账号隔离、离线重开及安装 NOT_RUN |
| 乙 · [#2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2) Java、Gateway 与鉴权 | #33 替代 #29 并合入主线。乙在 JDK 21 上报告 48 项通过。甲在干净检出复跑 48 项，另核对到期关闭、刷新与重新绑定 | 测试使用最小 Schema 和测试事件适配器。生产适配器未接入时退出及替换登录会失败并回滚。正式库角色、撤销写入与消费、容器及 Caddy 链路仍待联调 |
| 丙 · [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 数据、部署与 HTTP | [首轮交接](https://github.com/MilkyChocolate/PlugWorldIM/issues/9#issuecomment-7655611941)后，[Draft #34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34) 替代 #31。丙在 `a472451` [报告](https://github.com/MilkyChocolate/PlugWorldIM/issues/19#issuecomment-7671215418) 16 项离线、18 项 PostgreSQL 机制、22 项正式 Schema 测试通过，覆盖空库、重入、带数据升级与受控回退 | 甲未复跑 #34。正式迁移仍待主线集成，角色权限、六服务和 TLS 未验。好友与群接口及样例待确认 |
| 丁 · [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) 消息、Outbox 与同步 | 甲在 main 复跑 174 项独立检查。[WSS](wss.md)、[同步](sync.md)和[撤销事务](outbox-contract.md)已有约定。[#12](https://github.com/MilkyChocolate/PlugWorldIM/issues/12) 的撤销发布器 `df566c7` 另在分支，丁报告 6 项隔离集成测试 | 甲未复跑发布器。丁仍需逐文件核验版权和必要声明。主线有撤销接口，待接入实际事务与发布生命周期。消息持久化、提交后 ACK、分页查询及[集成用例](ding-integration-cases.md)仍待验证 |

### 甲的复测

甲从 main `6df876f` 单分支克隆，核对提交及工作区，确认无本地迁移输入。在 Windows x64 上分别运行以下检查，均退出 0。各项按一次运行计数。

- `mvn.cmd -B -ntp -f backend/java/pom.xml clean verify` 使用 Maven 3.9.15 和 JDK 25.0.2，目标 Java 21。切换至临时 JDK 21.0.13.1 后加 `-o` 离线复测。两次 Surefire 报告均为 48 项通过，失败、错误、跳过均为 0，含 17 项隔离 PostgreSQL 集成测试。
- JDK 21 下运行[临时 Java 客户端](desktop-inventory.md)，12 项会话断言通过。测试只经本机 HTTP/WS，未验证 Windows 客户端和 TLS。替换登录和退出均收到通用撤销原因，具体原因待生产适配器接入后复核。
- `pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1` 使用 `javac --release 21`，SyncInput 27、Messages 29、SyncCursor 59、SessionOutbox 19、SyncRequest 40，共 174 项独立断言。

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
