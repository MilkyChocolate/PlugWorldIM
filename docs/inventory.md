# PW-01 盘点汇总

**2026-12-14 · [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · 甲的盘点和汇总已结项**。按负责人决定，甲完成本人核对、汇总及独立构建验证后即可关闭 #9。各成员的许可与接口结论由本人通过 #2、#16、#11 跟进。分发前的第三方声明复核和安装版联合验收仍需单独完成。

甲在无私有输入的 `32f92a7` 独立检出验证 15 项隔离检查、74 项客户端测试、NSIS 打包和 JDK 21 的 236 项 Maven 测试，均退出 0。正式镜像构建遇到依赖下载失败，改用已验证的同一 JAR 和官方 JRE 21 运行层。在隔离六服务环境运行 [#55](https://github.com/MilkyChocolate/PlugWorldIM/pull/55) 的 HTTPS/WSS 六组检查通过。桌面侧联调发现的好友离线恢复问题见 [#56](desktop-inventory.md)。以下保留先前各轮盘点记录。

## 已收到的证据

| 负责人及目标 | 已核对的交付 | 未完成的工作与验证边界 |
| --- | --- | --- |
| 甲 · `clients/desktop`、`clients/shared/protocol-sdk` | [桌面与 SDK 清单及对接答复](desktop-inventory.md)覆盖依赖、资源、鉴权、回执和分页。已核对丁的 [SDK 问题清单](ding-sdk-review.md)，并答复[好友回执](https://github.com/MilkyChocolate/PlugWorldIM/issues/23#issuecomment-7688725010)、[成员标识](https://github.com/MilkyChocolate/PlugWorldIM/issues/19#issuecomment-7688727990)和[失败恢复](https://github.com/MilkyChocolate/PlugWorldIM/issues/24#issuecomment-7688741673) | 已完成客户端独立构建、账号分库与本地打包。离线整机重开、安装及服务联调 NOT_RUN |
| 乙 · [#2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2) Java、Gateway 与鉴权 | [#33](https://github.com/MilkyChocolate/PlugWorldIM/pull/33) 和 [#38](https://github.com/MilkyChocolate/PlugWorldIM/pull/38) 已合入。甲在 `88d25bd` 复跑 66 项，并用临时客户端验证默认 Core 接线，12 项会话断言通过 | 生产调度、容器及 Caddy 业务转发仍待联调 |
| 丙 · [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16#issuecomment-7675490485) 已完成丙侧盘点 | [#34](https://github.com/MilkyChocolate/PlugWorldIM/pull/34)、[#36](https://github.com/MilkyChocolate/PlugWorldIM/pull/36)、[#40](https://github.com/MilkyChocolate/PlugWorldIM/pull/40) 已合入。迁移、权限与基础设施复测见下表。好友事务及 HTTP 契约已随 [#42](https://github.com/MilkyChocolate/PlugWorldIM/pull/42) 合入 | [#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22) 仍缺 Java 容器健康检查与真实服务联调。默认好友路由已接入，群操作和成员事件消费未验 |
| 丁 · [#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) 消息、Outbox 与同步 | [#37](https://github.com/MilkyChocolate/PlugWorldIM/pull/37) 合入[会话撤销事务写入与单批发布](outbox-contract.md)。丁另报告 6 项独立 PostgreSQL/NATS 测试。甲已复测主线 Maven 和独立组件 | 甲未复跑独立 NATS 测试。[#46](https://github.com/MilkyChocolate/PlugWorldIM/pull/46) 已接入撤销调度和 Gateway 消费，甲未复跑 NATS 端到端测试。消息持久化、提交后 ACK、分页查询及[集成用例](ding-integration-cases.md)仍待验证 |

### 2026-12-14 · 甲的复测

Windows x64。测试仅使用本项目代码、临时数据和独立实例。下列结果均按最后一次运行计数，重试和专项子集不累加。

| 检出与入口 | 结果与边界 |
| --- | --- |
| `5c54d61` · `scripts/verify-data-migrations.ps1` | 退出 0，16 项离线、18 项迁移机制、22 项正式 Schema 通过。后两组使用临时 PostgreSQL 16.16 |
| 同基线 · `scripts/verify-db-permissions.ps1` | 退出 0，20 项通过。临时实例仅监听回环地址，使用 psql 16.2 和独立 LOGIN 验证权限。该套测试不证明密码认证 |
| 同基线 · `scripts/verify-deploy-config.ps1` | 退出 0，7 项通过，含 2 项离线配置、5 项 Docker 测试。覆盖密码认证、正式表与账本、受信任 TLS 探针、持久化重启及迁移失败时禁止启动 Java。未启动完整业务链路 |
| [#38 的 `b2f4566`](https://github.com/MilkyChocolate/PlugWorldIM/commit/b2f4566cb0dff51ec07171b61a3a9985a01dbea8) 和合并后 `88d25bd` | 各 66 项 Maven 测试通过。移除临时客户端对写入器配置的显式加载后，[12 项会话断言](desktop-inventory.md)仍通过，核实默认装配和轮询撤销原因 |
| [#42 的 `25182d5`](https://github.com/MilkyChocolate/PlugWorldIM/commit/25182d5cb0c95666ce57001c481422fbec15217a) | 89 项 Maven 测试通过，含 24 项 SocialPostgresTest。覆盖受限 Core 身份、双向并发、私聊唯一性、事件与回滚。好友 HTTP 与默认入口 NOT_RUN |

主线和两个候选分别从无私有输入的干净检出运行 `mvn.cmd -B -o -ntp -f backend/java/pom.xml clean verify`，JDK 21.0.13.1、Maven 3.9.15，均退出 0，失败、错误、跳过均为 0。不同检出之间有相同测试，不能相加。另见[临时 SQLite 契约实验](desktop-inventory.md)。

**复现注意事项**

- 权限检查最初未识别中文错误前缀。临时 PostgreSQL 设置 `lc_messages=C`，测试进程使用 C 语言环境后原断言通过。权限与迁移检查只在一次性实例显式设置 `PWIM_TEST_POSTGRES=1`，结束后已停止实例。
- 初次在系统临时目录下的检出运行时，`prepare-local.py` 把仓库内测试路径也当作临时目录，拒绝写入用例失败，临时检出出现未跟踪的配置文件。移至正常路径复测通过。建议丙优先排除仓库内非 `secrets/` 目标。镜像解析曾返回 403，按项目固定摘要拉取后完整测试通过。未修改部署脚本或系统信任。

### 2026-12-13 · 甲的历史复测

甲在 Windows x64 上从无本地迁移输入的干净检出复测，核对提交及工作区。以下命令最终均退出 0。重复运行不累计计数。

- `mvn.cmd -B -o -ntp -f backend/java/pom.xml clean verify` 使用 Maven 3.9.15、JDK 21.0.13.1 和已缓存依赖。`d1f9442` 的 65 项测试全部通过，失败、错误、跳过均为 0。包含 5 项正式 DDL 下的鉴权与撤销测试。此前 `6df876f` 在 JDK 25.0.2、21.0.13.1 均通过当时的 48 项。
- [临时 Java 客户端](desktop-inventory.md)的 12 项会话断言通过。通过回环 HTTP/WS 验证正式 DDL 和真实写入器下的 `REPLACED`、`LOGOUT`，未使用生产数据库，未验证 NATS、Windows 客户端或 TLS。
- `pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/test-ding-components.ps1` 使用 `javac --release 21`，SyncInput 27、Messages 29、SyncCursor 59、SessionOutbox 19、SyncRequest 40，共 174 项断言。Maven 的 DingComponentsTest 也覆盖这些组件，两组数字不相加。

## 可以推进的范围和阻塞项

按 [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 的 G0 条件，分项启动看该项所需材料、使用许可和接口确认。甲已在 #9 记录干净构建结果。以下判断不扩大已获授权的范围。

- **可继续**核对公开接口、运行独立检查和补齐缺项。各分支的现有工作按原任务跟踪。
- **客户端首阶段已获授权**。负责人确认桌面、SDK 代码及 3 个图像文件的使用和公开分发范围。没有随附字体文件。第三方依赖的分发核对及服务联调仍未完成，见[实际接入](desktop-inventory.md)。
- **部署集成仍受阻**。正式角色和独立基础设施已有实测，Java 容器健康检查、NATS 生产发布与 Gateway 消费、HTTPS/WSS 真实请求仍待 [#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22) 验证。
- **好友和群的剩余输入**。丙在业务事务内写事件，丁负责同步消费。甲接受首次 DIRECT 的两种通知分别刷新快照，并建议 `membership.changed` 增加受影响成员标识。见[甲侧答复](desktop-inventory.md)。同步响应字段仍待丁确认，锁序和稳定分页仍待乙丙丁实测。

## 接收门槛

逐文件白名单核验，不拷 Git 历史、嵌套仓库、符号链接指向的外部内容、自动化记录、秘密、个人数据库和缓存。记录每项许可证、必要声明、可公开结论及不确定性；未核验不得导入。盘点先列所需改动，再分派，不能代替组员开发。

独立标识覆盖 Java 包/Maven 坐标、产品与应用 ID、凭据命名空间、数据库目录、Compose/镜像名、资源及锁文件引用。主线 Java 组件已使用根包 `io.github.milkychocolate.plugworldim`。桌面标识 `io.github.milkychocolate.plugworldim.desktop` 已用于本地应用和 Windows 凭据命名空间。

每人提交本项目目标文件、可用/缺失、许可结论、独立构建依赖、真实验证命令/退出码及修复建议。甲的 #9 按本人交付关闭，其他分项由相应负责人跟踪。course-base 仍按项目的基线条件执行。

## 后续逐项记录模板

```text
目标组件 / 本项目路径 / 负责人 / 复核者：
工作类别（复用、改造、独立开发、验证）：
公开授权与许可证核验结论 / 必要版权声明：
可用能力 / 缺项 / 外部依赖 / 待确认契约：
本项目提交 / 命令 / 退出码 / 实际测试数 / 脱敏证据：
故障、限制、后续任务及独立性复测：
```
