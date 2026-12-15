# 甲的 AI4SE 五阶段证据

整理于 2026-12-15。人类负责人为甲（nilesthump），AI 工具为 Codex（GPT-6）。依据[同期记录](../README.md)、[桌面核验](../../desktop-inventory.md)和下列 PR 补整理。提示均为脱敏摘要，缺少原始追问时只记可核对的任务和修正。甲负责范围和取舍，GPT 辅助作者自查。各次回归有重叠，测试数按当次提交分别列出。

## 需求 · PW-01 · 12 月 12 至 13 日

[任务 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · [提交 e0730ad](https://github.com/MilkyChocolate/PlugWorldIM/commit/e0730adcc21e72bb17b817fc0217e4ce504ac0d4) · [PR #10 与自查](https://github.com/MilkyChocolate/PlugWorldIM/pull/10)

- **提示与决定**　甲要求领取可执行任务，随后要求同步最新主线。AI 列出身份、输入和工具缺项。甲确认账号和只读核验范围，先交付盘点，把代码导入和运行验收留到授权及依赖到位后。
- **修正与验证**　AI 复核发现初稿混用了已合入和候选分支结果。甲按各自基线重列[盘点表](../../inventory.md)。丁的批准仅覆盖原稿 `b662f8c`。最终候选在 Windows x64 用 Windows PowerShell 5.1 和 PowerShell 7 分别运行 `scripts/verify-bootstrap.ps1`、`scripts/test-bootstrap.ps1`，均退出 0，同一组 15 项隔离断言通过。产品运行当时为 NOT_RUN。

## 设计与规划 · PW-01 · 12 月 14 日

[#9 的接口复核](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · [提交 9c90f0f](https://github.com/MilkyChocolate/PlugWorldIM/commit/9c90f0f44375efc361899726520f4fa07d935d0b) · [PR #43 与自查](https://github.com/MilkyChocolate/PlugWorldIM/pull/43)

- **提示与决定**　甲授权回复[好友](https://github.com/MilkyChocolate/PlugWorldIM/issues/23#issuecomment-7688725010)、[成员身份](https://github.com/MilkyChocolate/PlugWorldIM/issues/19#issuecomment-7688727990)和[失败恢复](https://github.com/MilkyChocolate/PlugWorldIM/issues/24#issuecomment-7688741673)问题。AI 用单条分页说明两种通知可能分开到达，又用同群 B 的版本 5 和 C 的版本 1 说明按群比较会漏掉 C。
- **修正与验证**　甲接受私聊 ID 别名，分别恢复两类快照，按账号、事件种类、会话和受影响成员比较版本。成员字段由[丁随后确认](https://github.com/MilkyChocolate/PlugWorldIM/issues/14#issuecomment-7692328657)。Windows x64 用 Python 3.13.14 和 SQLite 3.50.4 构造 11 例，含失败回滚，全部通过，退出 0。临时程序未入库，未调用网络或 SDK。候选另跑 `pwsh -NoProfile -File scripts/test-bootstrap.ps1`，15 项通过，退出 0。

## 实现 · PW-04 · 12 月 14 日

[好友恢复 #56](https://github.com/MilkyChocolate/PlugWorldIM/issues/56) · [提交 5af5b47](https://github.com/MilkyChocolate/PlugWorldIM/commit/5af5b471708cd4470bb63a9ffd83f4a7e5ad599c) · [PR #59 与自查](https://github.com/MilkyChocolate/PlugWorldIM/pull/59)

- **提示与决定**　甲要求继续推进，确认修复断网重开丢失好友。AI 追踪到界面已显示 1 人，SQLite 仍为 0 人，并补查切号和迟到响应。甲沿用 v4 快照版本，校验账号和私聊 ID，完整写入后再显示，避免手动刷新误推进同步游标。
- **修正与验证**　补齐缺失的刷新方法后，Windows x64 干净检出执行 `./scripts/verify-client.ps1 -Package`，SDK 42、桌面 41、原生 6，共 89 项通过，退出 0。[隔离六服务联调](https://github.com/MilkyChocolate/PlugWorldIM/issues/22#issuecomment-7701789912)模拟 IPC 和凭据，使用真实 HTTPS、WSS 与 SQLite。工作区探针 26 项断言通过，退出 0。离线重开保留 1 人及原私聊，手动刷新后各 2 个。增量接口当时返回 404，游标保持 0。

## 测试与评审 · PW-08 · 12 月 15 日

[迟到回执 #68](https://github.com/MilkyChocolate/PlugWorldIM/issues/68) · [提交 8321523](https://github.com/MilkyChocolate/PlugWorldIM/commit/83215239ecacfce447186a7c6d7a0a783d027c09) · [PR #69 与自查](https://github.com/MilkyChocolate/PlugWorldIM/pull/69)

- **提示与修正**　甲要求定时核对进度并先推进一次。结合 #15 联调，核查成功回执迟到时界面仍显示一条失败和一条已确认的问题。AI 复核发现初版重试写入失败会覆盖首发记录。甲保留手动重试，按原连接单独跟踪已发出的会话与请求 ID，避免按正文误合并同文消息。
- **失败与复测**　Windows x64、Node 22.24.0，在桌面目录构建后运行 `node --test --test-reporter=spec tests/flow.test.mjs`。原实现有 2 项新增回归失败，初版另有 1 项失败，修正后 15/15，退出 0。全量客户端 99 项已包含这 15 项。
- **边界**　Edge 159 配合隔离服务和 #61 候选，模拟 IPC 与凭据，截留成功回执至 15 秒超时后再交付。[探针结果](https://github.com/MilkyChocolate/PlugWorldIM/blob/8321523/docs/desktop-inventory.md)为 29 项断言通过，退出 0。只发一帧，界面和 SQLite 均归并为一条，连续序号从 0 恢复至 1。同步返回 503，完全丢失回执后的历史补齐当时为 NOT_RUN。

## 交付 · Java CI · 12 月 15 日

[任务 #70](https://github.com/MilkyChocolate/PlugWorldIM/issues/70) · [提交 245eb90](https://github.com/MilkyChocolate/PlugWorldIM/commit/245eb9004303ff84f953b3ddf42dc1698a2b51cb) · [PR #71 与自查](https://github.com/MilkyChocolate/PlugWorldIM/pull/71) · [主线 6f4e1a0](https://github.com/MilkyChocolate/PlugWorldIM/commit/6f4e1a08a7fd52ec12f73cef0b434b8974bc27fc)

- **提示与决定**　甲要求接入 Java CI 并向乙确认。AI 辅助核对依赖、校验值和工作流。甲复用乙的验证入口，让 PR 与主线对同一轮生成的 JAR 做角色验证，避免重复维护套件判定。仅归档成功后的计数和摘要 JSON，保留 14 天，避免公开原始报告。
- **交付与复核**　Windows 干净副本用 JDK 21、Maven 3.9.15、psql 16.2 和 NATS 2.10.29 运行[验证脚本](../../java-ci.md) `./backend/java/verify-java.ps1`，指定本机工具路径，退出 0。合入后 Ubuntu 24.04 [Java 22 套 248/248](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49472063501)，失败、错误、跳过均为 0，[Bootstrap 15/15](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49472063622)。已在 [#8 回填](https://github.com/MilkyChocolate/PlugWorldIM/issues/8#issuecomment-7724870004)。

- **安装版补验**　甲要求测试 Windows 安装、卸载及原生功能。AI 对比发现安装包内的程序和构建目录程序摘要不同，逐字节核实仅有 Tauri 打包类型标记变化。甲按实际安装包留存摘要，用 Windows 通知历史核验到达，并以快捷键被占用时的真实界面验证降级提示。见 [#72](https://github.com/MilkyChocolate/PlugWorldIM/issues/72) 和[安装版验收记录](../../desktop-inventory.md)。

## 正式验收与英文交接 · PW-09 / PW-10 · 12 月 15 日

[正式记录 #88](https://github.com/MilkyChocolate/PlugWorldIM/issues/88#issuecomment-7739384518) · [验收表](../../acceptance.md) · [甲的英文报告片段和展示讲稿](contribution.md) · [交接 #91](https://github.com/MilkyChocolate/PlugWorldIM/issues/91)

- **提示与取舍**　甲要求按同一提交重建安装包和六服务、核对 Swagger 四份文档并按序验收。Codex 协助驱动安装版、核对接口和 SQL。甲指定长期证书与构建版本，保留首次失败和复测记录。同一会话里的迟到 ACK、丢弃首个成功 ACK 后由安装版重试，分别记录在 #68 和 #88。
- **交付与限制**　[4348f3c](https://github.com/MilkyChocolate/PlugWorldIM/commit/4348f3c5010f2f5e00b8eaf3d4ea641149834c05) 是团队的受测版本。安装版六项验收通过，Swagger 显示 13 个操作。HTTP 06 未运行，Python 默认严格校验仍受证书扩展限制。英文材料只覆盖甲的贡献。全组报告、20 分钟全员英文展示和 ZIP 解压复现仍需分别验收。
