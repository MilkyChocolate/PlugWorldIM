# 团队协作与交接

| 代号 | 职责 | 已知账号 / 确认依据 | 第一项工作与通过条件 | 可协助复核者（非合并门槛） |
| --- | --- | --- | --- | --- |
| 甲 | 桌面、SDK、CI、集成 | nilesthump，本人已确认账号与本轮 Git 署名 | [PW-01 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) 汇总各人结果，核对桌面/SDK 输入、许可、锁文件、资源与外部依赖 | 乙（常规），PW-01 的 SDK 盘点请丁复核 |
| 乙 | Java 入口、接入、鉴权 | Anran-code，已有 #1/#2 自认领 | 保留 #2，核对 Java 依赖、双角色装配、鉴权协议与 Mapper 输入，缺项写明 | 丙 |
| 丙 | 数据、好友、群、部署；额外承担本轮初始化 | MilkyChocolate；负责人明确本人为丙，连接账号与仓库所有者一致 | 完成本轮 PW-00 自查与交接；PW-01 核对迁移/回退、约束、容器与 HTTP 清单，提交可用项及缺项 | 丁（丙业务任务）；乙（本轮 PW-00） |
| 丁 | 消息、同步、Outbox | crimelody，[#11](https://github.com/MilkyChocolate/PlugWorldIM/issues/11) 自认领 | PW-01 核对发送、ACK、回执、同步正反例，提交可用项及缺项 | 甲 |

PW-01 中各人准备清单不代表已开展实现。材料到位后全员复核，再按依赖推进开发。

本轮初始化由丙因创建仓库而额外承担，不将其登记为甲；这只调整 PW-00 的执行者，不转移其他任务或共享目录的日常维护责任。Git 提交署名 Julia 已由本人确认，可与 GitHub 登录名不同。

## 协作流程

从最新 origin/main 建个人短期功能分支；认领 Issue 后只修改声明的范围。先协商跨模块契约，共享入口由目录负责人接线。提交 PR 前在干净的个人功能分支上 fetch/rebase 最新 origin/main，解决冲突后复测并推送功能分支。先开 Draft PR，提供预期、实测、命令、错误路径与回退。作者用自己的 GPT 辅助审核，在描述或评论记录审核摘要、人工取舍、修复及最终提交实测；CI 成功、分支包含最新 main、讨论解决后可自行合并，不要求其他成员批准。用合并提交整合，并在 main 复测。main 更新后重复 rebase/复测，补充最终版本自查；不直接推送 main，不改写共享分支。已发布个人分支的受控改写边界见 [工作约定](../AGENTS.md)。

负责人已明确采用“作者自查后自行合并”，覆盖较早的独立批准要求，与已有乙 Issues 约定一致，不修改原 Issues。GitHub 不支持作者正式批准自己的 PR，因此 required_approving_review_count=0；仍要求 PR、CI 与最新 main。跨模块契约继续由受影响负责人确认，不把 GPT 自查记录伪称为他人批准。保护方案说明文档按负责人要求删除，规则实际状态以 GitHub 回读为准。

## 记录模板（每次实际协作追加）

| 日期 / 工作编号 | 负责人 / 评审人 | 决策与理由 | Issue | PR | 候选 / 合并提交 | 测试与复测链接 | 结果 / 下一步 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2026-12-12 / 初始化准备 | 丙（MilkyChocolate） / 乙（尚未评审） | 保留 8 个现有 Issues；仅本地初始化与来源入口配置 | [任务索引](tasks.md) | 未创建 | e93ad963e910b35f22cb0c3099ef04c927b9c657；无合并提交 | [验证记录](bootstrap-validation.md) | 本地检查通过，待独立评审与远端授权 |
| 2026-12-12 / 初始化复核 | 丙 / 乙（尚未评审） | 明确本人为丙、额外承担 PW-00；修复过期状态与 AI4SE 提交引用 | [逐条复核](bootstrap-audit.md) | 未创建 | 基于 e93ad96 追加修订，不改写历史 | [验证记录](bootstrap-validation.md) | 远端操作仍未授权 |
| 2026-12-12 / PR 流程与 main 保护 | 丙 / 作者自查（GPT 辅助） | 负责人确认作者自查后自行合并，取消他人批准门槛；删除保护方案文档 | 不改已有任务 | 本分支尚未推送 | 基于 503bf6c 追加修订 | [保护实际回读](bootstrap-validation.md) | main 保护已启用，必需批准 0，PR/CI/同步/管理员约束保留 |
| 2026-12-12 / PW-01 初检 | 甲（nilesthump） / 丁核对 SDK | 甲核对桌面、锁文件、资源和接口，丁[记录对接问题](ding-sdk-review.md) | [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) | [#10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) | 初稿 `b662f8c` | [原检查](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/48965040520) | 初稿获丁批准，后续修改另行自查 |
| 2026-12-13 / PW-01 汇总 | 甲 / GPT 辅助作者自查 | 汇入乙、丙、丁的首轮证据，答复[客户端接口](desktop-inventory.md) | [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) | [#10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) | MilkyChocolate/PlugWorldIM 的 `docs/pw-01-desktop-sdk-inventory`，基线 `a786172`，最终提交见 PR | [174 项复测及缺项](inventory.md) | 起始工作区干净。只改[声明的六份文档](tasks.md)，待许可与独立构建验证 |
| 2026-12-13 / PW-01 会话复测 | 甲 / GPT 辅助作者自查 | 复测 #33、#34 和 #37 的鉴权链路，记录到期与重连规则，提出成员版本问题 | [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) | [#10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10) 已合入 `e72bf19`，后续 PR 见 #9 | MilkyChocolate/PlugWorldIM 的 `docs/pw-01-session-sync-handoff`，基线 `d1f9442` | [构建与测试](inventory.md)、[客户端核对](desktop-inventory.md) | 起始工作区干净。仅更新六份文档。待丙丁确认成员事件语义，客户端许可和全工程验证仍有缺项 |
| 2026-12-14 / PW-01 接口复核 | 甲 / GPT 辅助作者自查 | [好友回执与双事件](https://github.com/MilkyChocolate/PlugWorldIM/issues/23#issuecomment-7688725010)、[成员对象键](https://github.com/MilkyChocolate/PlugWorldIM/issues/19#issuecomment-7688727990)、[失败恢复](https://github.com/MilkyChocolate/PlugWorldIM/issues/24#issuecomment-7688741673) | [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) | 上轮 [#39](https://github.com/MilkyChocolate/PlugWorldIM/pull/39) 已合入 `b9f9606`，本轮见 #9 | MilkyChocolate/PlugWorldIM 的 `docs/pw-01-friend-member-review`，基线 `88d25bd` | [部署和候选复测](inventory.md)、[临时契约实验](desktop-inventory.md) | 起始工作区干净。只改六份文档。同步响应的成员字段待丁确认，桌面导入仍受阻 |
| 2026-12-14 / PW-04 首阶段 | 甲 / GPT 辅助作者自查 | Windows 桌面、协议 SDK、本地资源和验证脚本 | [#44](https://github.com/MilkyChocolate/PlugWorldIM/issues/44) | PR 与合并记录回填 #44 和 #9 | 基线 `935461f`，实现 `4d12f8a` | [49 项客户端测试和打包](desktop-inventory.md) | 启动时工作区干净。构建缓存和安装包不提交。下一步按已确认契约联调默认服务、成员投影并验收安装版 |
| 2026-12-14 / PW-04 群聊 | 甲 / GPT 辅助作者自查 | 建群、邀请、可见成员与事件同步 | [#53](https://github.com/MilkyChocolate/PlugWorldIM/issues/53) | 首阶段 [#47](https://github.com/MilkyChocolate/PlugWorldIM/pull/47) 已合入 `52b435a`。本阶段 PR 和合并提交见 #53、#9 | `feat/pw-04-group-client` 从 `acad2ac` 创建，同步 #52 后验证 | [客户端与默认服务验证](desktop-inventory.md) | 起始工作区干净。仅改桌面、SDK、测试及甲侧交接记录。临时探针、安装包不提交。下一步对接增量查询与消息 ACK |
| 2026-12-14 / PW-04 好友 | 甲 / GPT 辅助作者自查 | 好友刷新、私聊入口及离线重开，汇总[六服务联调](https://github.com/MilkyChocolate/PlugWorldIM/issues/22#issuecomment-7701789912) | [#56](https://github.com/MilkyChocolate/PlugWorldIM/issues/56) | [#54](https://github.com/MilkyChocolate/PlugWorldIM/pull/54) 已合入 `34e2866`，本次 PR 及合并记录见 #56 | `feat/pw-04-offline-friends` 从 `32f92a7` 创建 | [断网重开与账号隔离](desktop-inventory.md) | 甲的 #9 已按本人交付结项。启动时工作区干净，安装包和临时配置不提交。实际增量、消息及安装版联合验收待完成 |
| 2026-12-15 / PW-04 续期 | 甲 / GPT 辅助作者自查 | 续期沿用当前账号的工作区，只替换连接。退出或被替换仍清空界面 | [#65](https://github.com/MilkyChocolate/PlugWorldIM/issues/65) | [#59](https://github.com/MilkyChocolate/PlugWorldIM/pull/59) 已合入 `84f2b84`，本次 PR、提交和复测见 #65 | `fix/pw-04-session-continuity` 从 `a85f8b8` 创建 | [续期与换号验证](desktop-inventory.md) | 起始工作区干净。临时联调脚本和安装包不提交。断线历史补齐待 #14，安装版联验待 PW-09 |
| 2026-12-15 / PW-08 迟到回执 | 甲 / GPT 辅助作者自查 | 同一连接上的原发送超时后仍能收到提交确认，按会话和请求 ID 归并 | [#68](https://github.com/MilkyChocolate/PlugWorldIM/issues/68)、[联调约定](https://github.com/MilkyChocolate/PlugWorldIM/issues/15#issuecomment-7721119969) | [#67](https://github.com/MilkyChocolate/PlugWorldIM/pull/67) 已合入 `fd86bf3`，甲的 PR 和复测见 #68 | `fix/pw-08-late-ack` 从 `fd86bf3` 创建 | [SQLite 和推送联调](desktop-inventory.md) | 启动时工作区干净，临时服务、探针和安装包不入库。完全丢失 ACK 后的历史补齐待 #14 |
| 2026-12-15 / PW-09、PW-10 甲侧交接 | 甲（nilesthump） / GPT 辅助作者自查 | 按同一安装包和六服务核对，区分安装版、接口对端和早期模拟探针 | [#88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88)、[#91](https://github.com/MilkyChocolate/PlugWorldIM/issues/91) | 交接 PR 与合并复测见 [#91](https://github.com/MilkyChocolate/PlugWorldIM/issues/91) | 验收提交 [4348f3c](https://github.com/MilkyChocolate/PlugWorldIM/commit/4348f3c5010f2f5e00b8eaf3d4ea641149834c05)，文档分支 `docs/pw-10-jia-evidence` 起点 `9031595` | [六项实测](acceptance.md)、[英文个人材料](ai4se/jia/contribution.md) | 仅交接甲的证据，未提交演示视频或本机环境。全组报告、展示及 ZIP 复现待验 |

初始化记录为当时状态。[#28](https://github.com/MilkyChocolate/PlugWorldIM/pull/28) 已合入流程修订，较早的独立批准门槛已被更新。

## 每次交接必须包含

目标仓库、分支、真实提交、未提交文件及归属；范围与契约；实际命令、退出码、测试数、失败和复测；Issue/PR/作者自查链接（他人协助复核可选）；阻塞和最小输入。不得把 NOT_RUN 写成通过，不能替他人署名或填写虚构评审。公开不含学号、联系方式、令牌、聊天正文或私有来源关联。
