# 丙的 AI4SE 五阶段证据

整理日期：2026-12-14。人类负责人：丙（MilkyChocolate）；AI 工具：Codex。历史对话各轮实际模型未逐轮核验，统一记为未知，不从工具名称推断模型。

这些记录是依据本次协作会话、已发布 Issue、PR、真实提交与测试结果补整理的阶段证据，不是声称当时已经写下的逐轮日志。提示仅摘录与工作有关的真实片段；AI 回复除标明引语外均为摘要。AI 主代理的技术判断、子代理实现与负责人的实际决定分别记录。GPT 辅助自查不是其他成员独立批准，最终责任仍由负责人承担。

| 阶段 | 记录 | 本项目实际提交与可核验产物 |
| --- | --- | --- |
| 需求 | [需求与边界](requirements.md) | [40c85a4](https://github.com/MilkyChocolate/PlugWorldIM/commit/40c85a4c760503703035d52c6ee9bb2988fe0df4)：#19 所需正式表、约束、迁移与验证 |
| 设计与规划 | [设计与协作取舍](design.md) | [c3563c9](https://github.com/MilkyChocolate/PlugWorldIM/commit/c3563c9a21d8b89ab8e40d988060665c74a0b4f6)：独立数据库身份及迁移/授权分阶段设计 |
| 实现 | [实现过程](implementation.md) | [40c85a4](https://github.com/MilkyChocolate/PlugWorldIM/commit/40c85a4c760503703035d52c6ee9bb2988fe0df4)、[c3563c9](https://github.com/MilkyChocolate/PlugWorldIM/commit/c3563c9a21d8b89ab8e40d988060665c74a0b4f6)、[4fa534f](https://github.com/MilkyChocolate/PlugWorldIM/commit/4fa534f8c5dab14e4619c44ea730efa4da9fcef9)：迁移、权限、部署配置 |
| 测试与评审 | [实测、失败与复测](verification.md) | 上述三个提交内的测试及脚本；对应 PR #34、#36、#40 的自查、CI 和 main 复测 |
| 交付 | [阶段交接与未完成项](delivery.md) | [4fa534f](https://github.com/MilkyChocolate/PlugWorldIM/commit/4fa534f8c5dab14e4619c44ea730efa4da9fcef9)：#21 阶段交付；完整产品交付 NOT_RUN |

提交引用证明相应产物已进入本项目，并不证明每项设计是在该提交时首次提出。相同提交可以支持多个阶段，但不重复计算贡献或测试数量。

本轮覆盖 [#16](https://github.com/MilkyChocolate/PlugWorldIM/issues/16) 盘点、[#19](https://github.com/MilkyChocolate/PlugWorldIM/issues/19) 迁移、[#20](https://github.com/MilkyChocolate/PlugWorldIM/issues/20) 权限、[#21](https://github.com/MilkyChocolate/PlugWorldIM/issues/21) 配置，以及交给 [#22](https://github.com/MilkyChocolate/PlugWorldIM/issues/22) 的部署联调边界。#19 仍有跨模块协议待确认；#20、#21 已按调整后的范围完成。#23 尚未实现，后续记录应随实际 PR 同步更新。

PW-00 初始化历史证据见[总索引](../README.md)及实际提交 [e93ad963e910b35f22cb0c3099ef04c927b9c657](https://github.com/MilkyChocolate/PlugWorldIM/commit/e93ad963e910b35f22cb0c3099ef04c927b9c657)；本目录重点补齐 #16 与 #19–#21。

本目录是证据记录，不替代 GitHub 上的任务、依赖和验收清单。每个后续 PR 应补充真实提示、AI 建议、负责人取舍、最终提交、实际命令和失败复测；没有执行的项目写 NOT_RUN，缺少输入写 BLOCKED。最终 Windows 安装验收、英文报告、全员展示与 ZIP 交付均未由本轮证明完成。

## 后续阶段

- 2026-12-15：[#26 鉴权文档续作](http-integration.md)、[Draft PR #80](https://github.com/MilkyChocolate/PlugWorldIM/pull/80)。六项鉴权/用户操作接入 Swagger 第三份文档，不改 Java/SDK/同步契约。root 从 e96d4af 干净归档运行静态 5/5、HTTPS 8/8 全部通过；独立 HTTPS Edge 三文档切换及鉴权 Try it out 200，截图已检查，资源已清理。自查修正网关 413 与用户名末尾换行边界，两次私有浏览器自动化脚本定位失败修正后通过，详见阶段页。e96d4af 的 Java/Bootstrap CI 成功；后续只补记录，最终 head CI 在 PR 回读。乙已在 PR #80 确认六项接口契约静态复核通过。同步甲 #82 后无冲突 rebase 到 main6931740，运行输入逐文件相同，静态5/5和Bootstrap复测通过；重写后候选CI另回读，#26不提前关闭。

- 2026-12-15：[HTTP 文档、Swagger UI 与集成验收 #26](http-integration.md)。[Draft PR #74](https://github.com/MilkyChocolate/PlugWorldIM/pull/74) 提供本地 Swagger UI、契约、静态接线与调用/英文演示。主代理从修复候选 adc5c69 干净归档复跑：静态 4/4、真实 HTTPS 6/6 通过，退出 0；首轮两项失败与修复保留。实际本地浏览器文档切换、HTTPS Try it out 好友请求 200；安装版/同步消费者未冒充完成。AI4SE、Issue TODO 与交接已同步，仍 Draft、未合并。

- 2026-12-14：[六服务部署集成 #22](deployment-integration.md)。PR #60；前阶段六项验收通过。修复 PostgreSQL 提前健康的启动竞态，新增镜像内标准库探针和两角色健康检查；主代理从候选 d116d88 干净归档独立运行八项容器验收，全过，退出 0、244.560 秒，包含 DB 故障恢复和真实 Gateway 改端口。旧 Maven 层缓存中的 62 项不冒充本次重跑。向甲交付 Windows 信任步骤，实际客户端验证归桌面/最终联调，不作为 #22 结单前置。按负责人最新授权由主代理等最终 CI 后合并并复测 main。

- 2026-12-14：[群加人与可见成员快照 #25](group-members.md)。从 main2cfe5df 接续，Draft PR#49跟踪。成员专项46通过；创建回归发现1项过时OpenAPI路径总数断言，最小修复后主代理完整Java231项通过（含创建67、成员46），基础与15项隔离检查通过。保持Draft，公共入口/HTTPS/桌面/同步联调NOT_RUN。

- 2026-12-14：[建群与创建回执 #24](group-create.md)。单一执行代理交付；主代理同步 main52b435a 无冲突，独立完整 Java 185 项通过（包含专项 PG25、HTTP42），基础检查及15项隔离检查通过。默认建群入口、HTTPS/桌面/同步联调 NOT_RUN；按负责人要求暂缓 Draft PR。

- 2026-12-14：[好友事务核心与 HTTP #23](social-core.md)。原核心候选专属 24 项、全 Java 89 项通过，同步 main6534088 后候选 fefbf96 实际全套 90 项通过。甲确认字段与双事件策略后，HTTP候选 ce393dd 由主代理独立复验：专项 51 项、同候选完整 Java 117 项通过（包含专项，不跨版本相加）。默认入口、完整快照、实际成员消费和最终集成仍需各自证据，PR #42 保留 Draft、#23 不提前关闭。上文五阶段汇总保留整理时的历史边界。
