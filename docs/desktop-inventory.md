# PW-01 · 桌面与协议 SDK 核验

2026-12-12 初检，2026-12-15 更新 · 甲（nilesthump） · [总任务 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · 丁已[核对 SDK 盘点](ding-sdk-review.md)。

## PW-08 自动发布、双向收发与成功回执丢失 · 2026-12-15

甲在 [#75](https://github.com/MilkyChocolate/PlugWorldIM/issues/75) 接续 [#15 联调](https://github.com/MilkyChocolate/PlugWorldIM/issues/15#issuecomment-7726270945)。后端与部署来自丁的 [#61 候选 d25b49d](https://github.com/MilkyChocolate/PlugWorldIM/commit/d25b49dc15e27c241c45c57db9cf5bdbad732179)，其 `clients`、`scripts`、`deploy` 与 `6cdba7b` 相同。本结论只覆盖该组合。

Windows x64 的 Edge 159 打开两个隔离上下文，各自登录、绑定 WSS 并打开同一私聊。临时测试桥模拟 Tauri IPC、系统凭据和窗口能力，按账号执行真实 SQLite 事务。仅 Node 22.24.0 测试进程信任该次 Caddy 公开 CA。HTTPS/WSS 经 Caddy 接入真实 Gateway 和 Core，连接 PostgreSQL 16 与 NATS 2.10.29。Core 由默认定时任务自动发布事件，全程未手工向 NATS 写入。

| 操作 | 首轮与重启后复测观察 |
| --- | --- |
| A 向 B 发一条文本 | 桥仅丢弃 A 的首个 committed ACK，不截断推送。两端各收到一次相同消息的推送。B 已显示一条，A 超时后暂有 FAILED 和 SENT 两行，双方会话连续序号分别为 0 和 1。 |
| A 在原连接点击重试 | 核对请求 ID、会话和正文不变，两次回执的消息 ID、序号 1 和创建时间一致。A 归并为一行，B 仍为一行，双方 SQLite 均为一条 SENT。重试前后 PostgreSQL 均为一条消息和一条已发布的关联事件，下一序号均为 2。 |
| B 回复 A | 两端各显示两条，发送人、内容及顺序一致，SQLite 无未决行。会话连续序号均为 2。会话内两条消息、两条已发布事件，下一序号为 3。 |

第一次观察到超时用时 15.063 秒，重试的请求与消息 SHA-256 前 12 位为 `b6c7ce9f9367`、`cd3ddc71e8a0`。关闭测试页面后，只重启 Core 和 Gateway 两个容器，原两条消息和两条已发布事件仍在。待服务恢复健康后用新账号、新连接重复上述步骤，用时 15.105 秒，摘要为 `084da0a60f98`、`983cdb325b60`。两轮各 61 项断言通过，退出 0。未覆盖原连接跨重启恢复。

### NATS 中断与恢复

另用三对临时账号，各在两端绑定后只停 NATS，再发送一条文本。中断期间 A 收到 committed ACK，A 有一条 SENT，B 为空，双方均无推送，关联事件的 `published_at` 为空。恢复后原有两条 WSS 连接各收到一次匹配的实时帧，双方界面和 SQLite 各有一条消息，各自连续序号为 1。三轮各 24 项断言通过，退出 0。以上五轮共 7 条消息、7 条已标记发布的事件，每条 `attempts=1`。三次观察均在收件端实际看到消息，不能保证其他重连时序都不会漏帧。

### 验证边界与后续

- `./scripts/verify-client.ps1` 通过 SDK 42、桌面 51、原生 6 项。JDK 21、Maven 3.9.15 离线执行 `clean verify`，选择 MessagePostgresTest、MessageEntryTest、AuthPostgresTest、NatsMessageIT、NatsMessagePublisherIT 和 NatsRevocationIT，35 项通过。两条命令均退出 0。Core、Gateway 使用同一 JAR，SHA-256 为 `7ED502F7463F8FF209631AF29F0B937D0FF06F5AFF98084FDF681BB84F12DFFE`。本次显式执行了新增发布器套件，已[向乙丁说明 CI 覆盖范围](https://github.com/MilkyChocolate/PlugWorldIM/issues/8#issuecomment-7726552527)。
- 安装版真实登录 **BLOCKED**。复用下方 NSIS 包，在未修改 Windows 信任的环境中，用已在该服务注册的测试账号登录，提示 `Connection unavailable` 并留在登录页。默认 TLS 健康检查报 `PartialChain`，仅测试进程信任同一服务公开 CA 后返回 200。安装版 WebView2 WSS 未进入，记为 NOT_RUN。安装、退出、卸载均退出 0，临时安装、隔离服务和测试卷已清理。下一步按[部署交接](../deploy/README.md#windows-client-trust-handoff)在信任已核实的隔离 Windows 环境复测。
- [#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) 增量查询仍返回 503，用户游标保持 0。未验证 ACK 完全丢失后不点重试、跨连接靠历史补齐，未计为完整 AT-04 或 AT-06。后合入的 [#74](https://github.com/MilkyChocolate/PlugWorldIM/pull/74) 调整了 Caddy 和 Compose 的文档入口，不在此候选部署范围。

## PW-04 Windows 安装版验收 · 2026-12-15

甲在 [#72](https://github.com/MilkyChocolate/PlugWorldIM/issues/72) 验收 `a49cc52` 打包的 NSIS 0.1.0 x64。复测基线 `6f4e1a0` 的 `clients` 与 `scripts` 相同。Windows x64 10.0.26200、WebView2 158.0.4370.61。使用测试目录和当前用户安装模式，先核对没有同名进程、历史安装、快捷方式、启动项或应用数据。未改系统信任、通知设置或服务端。

| 操作 | 观察结果 |
| --- | --- |
| 安装与启动 | `PlugWorldIM_0.1.0_x64-setup.exe /S /D=<临时空目录>` 退出 0。卸载项和桌面、开始菜单快捷方式都指向测试安装目录。启动后通过 Windows UI Automation 看到本地登录页。最大化出现还原按钮，点击后恢复。 |
| 离线夹具 | 本地 8443 无监听。只写随机账号指针且缺少续期值时，界面显示会话已过期。改用临时随机账号、会话及无效测试值，进入离线工作区。每次使用前确认槽位为空，结束后确认测试项已移除。 |
| 主题和语言 | 从冰蓝切换暖橙，再切日语和简体中文，设置页标题随之切换。`language.txt` 依次为 `ja-JP` 和 `zh-CN`，`appearance.json` 仍为 `["warm",16,1.0]`。 |
| 系统通知 | 点一次 Test notification。按应用 ID 查询 Windows 通知历史，匹配预期英文正文的通知从 0 条变为 1 条。横幅是否可见未核实。 |
| 快捷键和托盘 | 设置页显示已注册。关闭窗口后进程仍在且窗口隐藏，Ctrl+Shift+Space 让同一窗口可见并置前。再关闭后调用托盘图标，窗口再次可见。 |
| 重启和快捷键冲突 | 第一次从托盘退出。临时占用相同组合键后重启，中文登录页正常出现，离线设置仍显示暖橙，并明确提示全局快捷键不可用。释放临时注册，托盘菜单的隐藏、打开、退出均生效，进程退出 0。 |
| 静默卸载 | `uninstall.exe /S` 退出 0，安装目录、程序、卸载项和两处快捷方式均消失。默认保留安装路径记录、偏好、三个测试账号库和 WebView2 缓存。按创建时间、专用路径和文件清单核验后单独清理这些测试残留，复查均已移除。 |

首次按整文件比较时，已安装 EXE 与 release 目录 EXE 的 SHA-256 不同。对两个 15,351,296 字节的文件逐字节比较，唯一差异为偏移 `0xb81a62` 起的 3 字节，Tauri 的 `__TAURI_BUNDLE_TYPE_VAR_UNK` 变为 NSIS 对应的 `NSS`。本次验收的安装包 SHA-256 为 `5154E06076ABECD8172250FA9AC582AA52C79F26935C583F039700A2B67DFF82`，已安装主程序为 `F02BBB741800DEAF21F28EFD2A109E0DD9FF58A1FAA6759C92DBBC752C949501`。

另在 `6f4e1a0` 干净副本执行 `./scripts/verify-client.ps1`，Node 22.24.0、npm 10.9.9、Rust 1.100.1，退出 0。SDK 42、桌面 51、Rust 6，合计 99 项通过。Rust 覆盖 Windows 凭据管理器独立测试槽位轮换及清除、传输限制、外观与语言文件、SQLite 分库和失败回滚。常规运行暂跳过的 `sdk_transactions` 使用 SDK 生成的真实批次单独运行通过，已计入 6 项。

本轮使用的是安装后的窗口与系统接口。真实服务登录、通知被系统拒绝时的表现、[六项端到端场景](acceptance.md)在本轮安装版测试中为 NOT_RUN。

## PW-08 同一连接上的迟到回执 · 2026-12-15

[甲的 #68](https://github.com/MilkyChocolate/PlugWorldIM/issues/68) 接续 [#15 丢回执后重试验证](https://github.com/MilkyChocolate/PlugWorldIM/issues/15#issuecomment-7719471061)。发送者也会收到自己的消息推送。推送外层 ID 是服务端消息 ID，无法据此判断它对应哪一次本地发送。超时后仍保留原连接已写出的会话和请求 ID，收到匹配的成功回执时由 SQLite 事务核对身份、正文和序号，再归并记录。断开连接时清除这些标识，未确认的记录仍可用原请求重试。

### 隔离验证

主线 `fd86bf3` 的 [Gateway 推送](https://github.com/MilkyChocolate/PlugWorldIM/pull/67) 配合 [#61 候选 797f116](https://github.com/MilkyChocolate/PlugWorldIM/commit/797f116) 的发送事务。Windows Edge 159 运行桌面构建产物，临时桥接模拟 Tauri IPC 与凭据，实际使用按账号隔离的 SQLite 和经 Caddy 的 HTTPS、WSS。测试桥截留首个成功 ACK，读取本次已提交的 Outbox 事件，向隔离 NATS 重投相同事件两次。Gateway 只回送一次。等桌面 15 秒超时出现重试按钮后，将截留的 ACK 原样交给原连接，全程不点击重试。

| 收到迟到 ACK 后 | 请求 / 消息的 SHA-256 前 12 位 | 界面与 SQLite | 连续序号 | 关联消息 / 事件 |
| --- | --- | --- | --- | --- |
| 原版本 | `5f02ae23c5ff` / `b806064977c2` | 一条失败、一条已确认 | 0 | 1 / 1 |
| 修复后 | `9517e084a9a4` / `28a9ffa3d221` | 一条已确认 | 1 | 1 / 1 |

两次都只发出一帧。确认前仍可能同时显示失败记录和推送，不能按相同文本判定为同一条。同步接口返回 503，用户游标保持 0。完全丢失 ACK 且未重试时的历史补齐、生产定时发布和 Windows 安装版联合验收均为 NOT_RUN。运行命令、退出码、自查与主线复测见 #68 及其 PR。回退可另开 PR 撤销本次合并，无需更改数据库。

## PW-04 自动续期和草稿 · 2026-12-15

[甲的 #65](https://github.com/MilkyChocolate/PlugWorldIM/issues/65) 修复登录续期后当前聊天关闭、未发送文字丢失的问题。只有用户、会话 ID 和会话代次均相同才复用工作区。已关闭的对话不会重新打开。退役旧连接后使用新令牌绑定，先读取当前对话的本地记录，绑定成功再同步。未确认的发送保留原请求供手动重试。草稿只在内存中，退出、换号或会话失效时清空。

在 Windows Edge 159 加载桌面构建产物，使用隔离六服务的真实 HTTPS 和 WSS。打开私聊输入草稿，只将页面时钟前移 880 秒，等待 30 秒定时检查触发真实续期。主线 `a85f8b8` 的第二次绑定成功后输入框消失，重开草稿为空。修复后输入框保持挂载，草稿原样保留。设置页手动续期后返回仍可发送，只有手动点击时发出一帧。退出后换另一个账号打开同一私聊，输入框为空，另一端登录替换当前会话后回到登录页。

服务端使用 [#61 的候选 797f116](https://github.com/MilkyChocolate/PlugWorldIM/commit/797f116)，消息发送用其真实提交回执。临时桥接模拟 Tauri IPC、系统凭据及窗口能力，按账号执行真实 SQLite 事务。测试进程单独信任本地 Caddy 根证书。增量同步返回 503，历史补齐及安装版验收为 NOT_RUN。命令、退出码和合并复测见 #65。可另开 PR 回退，无需迁移数据库。

## PW-04 好友刷新与离线恢复 · 2026-12-14

[甲的 #56](https://github.com/MilkyChocolate/PlugWorldIM/issues/56) 接续[群聊 PR #54](https://github.com/MilkyChocolate/PlugWorldIM/pull/54)。对方添加自己后，可在好友页点击“刷新好友”，再选择新好友发起私聊或建群。断网重开时，用保存的会话恢复上次成功读取的好友与私聊入口。刷新失败会保留上次的列表。

登录、加好友后的回读和手动刷新都先校验完整好友列表，再写入当前账号的 SQLite 快照。收到添加回执时还需在列表中找到对应用户和同一私聊 ID。手动刷新不推进用户同步游标。独立刷新和同步都在请求前读取快照版本，若期间已有其他结果提交，迟到写入失败并保留已提交数据。沿用 v4，无需迁移数据库。

| 核验 | 结果 |
| --- | --- |
| 复现 | 在 `32f92a7` 的独立栈中，添加后在线好友 1 人、SQLite 0 人，保留凭据离线重开后好友和私聊入口均为 0。对方添加我后，刷新群聊会看到第 2 个私聊，好友仍为 1 人 |
| 修复后 | 相同服务端下添加后 SQLite 有 1 人，离线重开仍有 1 人及原私聊。对方添加我后，手动刷新得到 2 人和 2 个私聊，可直接建群、邀请。独立刷新后游标保持 0。替换登录后旧工作区清空，新账号读取独立数据库 |
| 自动化 | `./scripts/verify-client.ps1 -Package` 运行 SDK、桌面、Rust 和 NSIS 构建。原生 `sdk_transactions` 现有十批 SQL，含独立写入的好友快照。临时 Edge 检查覆盖三语、键盘刷新、断网重试和离线禁用刷新 |
| 环境与限制 | 测试进程单独信任 Caddy 公开根，使用真实 HTTPS/WSS、正式角色与迁移，模拟 Tauri IPC 和凭据，使用按账号分开的 SQLite。直接运行的 Java 制品来自宿主 JDK 21，按仓库运行阶段放入官方 JRE 21 镜像。未修改 Windows 信任库。安装版 AT-03 为 NOT_RUN，真实增量服务和消息 ACK 仍待接入 |

命令、退出码、自查和合并复测见 #56 及其 PR。回退可用新 PR 撤销该合并。原有 v4 读写格式兼容，回退会失去独立刷新功能，无需删除本地数据库。

## PW-04 建群或邀请后的首次刷新 · 2026-12-15

甲在 [#81](https://github.com/MilkyChocolate/PlugWorldIM/issues/81) 核对写入回执与随后的群聊列表。若界面提示写入成功但列表刷新失败，请点“刷新群聊”，无需重新建群或邀请。首次读取会等到所有分页结束，再核对回执指向的群及全部所选成员，包括原本已在群中的人。缺项时保留上一次的列表与本地缓存。成员可能在两次请求之间发生变化，手动刷新仍按当前可见结果更新，缺项本身不作为撤权判据。

在 `f43bb81` 的隔离副本中，测试只替换桌面 HTTPS 的 IPC 返回值，使用真实 SQLite。注入加人成功后列表为空的响应，原有两条成员记录和一个无消息群入口都降为零。建群后目标用户只出现在其他会话时也未提示刷新失败。构建后运行 `node --test --test-reporter=spec tests/groups.test.mjs`，修复前 8 项通过、2 项失败（退出 1），修复后 10 项全部通过（退出 0）。覆盖保留旧快照、零新增、禁止重发、手动恢复和跨页读取。未在真实服务上注入缺项。

## PW-04 建群、邀请和成员同步 · 2026-12-14

甲在 [#53](https://github.com/MilkyChocolate/PlugWorldIM/issues/53) 接续[首阶段 PR #47](https://github.com/MilkyChocolate/PlugWorldIM/pull/47)。群接口见 [#48](https://github.com/MilkyChocolate/PlugWorldIM/pull/48)、[#49](https://github.com/MilkyChocolate/PlugWorldIM/pull/49) 和[默认路由 #52](https://github.com/MilkyChocolate/PlugWorldIM/pull/52)。

- 在好友页点“创建群聊”，选择 1 至 100 位好友。进入群聊后，从“群成员”邀请其他好友。已有成员不再列为候选。会话列表和好友页都可刷新群聊。
- 未收到可核对的写入结果时，点“查看请求”后可原样重试。请求标识和目标在当前账号会话内保留，刷新凭据可继续使用。放弃重试不会撤销服务端已完成的操作。退出、切号或重启后先刷新群聊，避免重复创建。写入已确认但读取失败时只需刷新。
- 成员按会话与用户组合游标读取，边界失效会弃掉临时页，从头再读一次。登录、写入后及手动刷新独立于消息同步。每轮完整校验后才替换本账号快照，迟到结果不能覆盖新快照。独立刷新不推进用户游标。
- 按[丁确认的成员投影](https://github.com/MilkyChocolate/PlugWorldIM/issues/14#issuecomment-7692328657)，`membership.changed` 以 `subjectId` 标识会话，同级 `userId` 指向受影响成员。同账号内按会话和成员分别比较修订号。快照、事件及游标同事务提交。缺少成员或快照冲突时保留进度，等待重试。
- SQLite 从 v3 升为 v4，保留消息、原有快照、事件和进度。验证旧客户端回退前应先停用新版，在副本上恢复升级前的账号库。旧版无法打开 v4，不能只回退可执行文件或手改版本号。

### 验证范围

运行 `./scripts/verify-client.ps1 -Package`。本阶段原生集成测试使用九批实际 SDK 事务，包含成员事件和带版本校验的独立刷新。提交、各层计数及构建记录见 #53 关联 PR。

| 验证 | 结果与边界 |
| --- | --- |
| 客户端 | SDK 38 项、桌面 30 项通过，覆盖旧库升级、同请求重试、跨页失败、会话更换和并发快照。桌面测试在 IPC 或 HTTP 边界模拟，使用真实编解码和 SQLite |
| 交互 | 临时 Edge 测试覆盖三种语言、两种窗口大小，验证键盘选择、筛选、多选、原样重试、成员查看及拒绝后重选。使用隔离账号和模拟服务 |
| 默认群路由 | 在 `e71f1e6` 的隔离 Java 测试中，通过 Gateway、Core 和 PostgreSQL 16 实测 SDK。78 次回环请求、37 项 Node 断言及 1 项 JUnit 通过。创建后丢回包再重放、邀请、空新增、403、409、注销后 401 均符合预期。107 行按 100 和 7 分页，撤销边界会话可见性后重读 105 行 |
| 联合验收 | 使用 `db-only` 及正式迁移，临时探针与数据库不入库。安装版经 TLS、NATS 和正式数据库角色的整体联调 NOT_RUN。消息提交、ACK 与用户增量服务实测仍依赖 [#14](https://github.com/MilkyChocolate/PlugWorldIM/issues/14) 和 [#15](https://github.com/MilkyChocolate/PlugWorldIM/issues/15) |

## PW-04 首阶段 · 2026-12-14

甲在 [#44](https://github.com/MilkyChocolate/PlugWorldIM/issues/44) 接入 [Windows 桌面](../clients/desktop/package.json)和[协议 SDK](../clients/shared/protocol-sdk/package.json)，实现提交 `4d12f8a`。负责人已确认这两部分代码的改造、公开提交和分发权限。下方原始盘点中的只读限制及工具缺项记录当时情况。

### 资源和依赖

| 项目 | 实际接入与验证 |
| --- | --- |
| 界面 Logo | [logo.png](../clients/desktop/src/ui/logo.png) 为 1254 × 1254。构建前后 SHA-256 相同。登录、导航、窗口栏和页面图标使用本地文件 |
| Windows 图标 | [icon.ico](../clients/desktop/src-tauri/icons/icon.ico) 共 7 帧，[icon.png](../clients/desktop/src-tauri/icons/icon.png) 为 256 × 256。两者进入 Tauri 配置，NSIS 显式使用 ICO。实测 EXE 和安装程序的 32 × 32 图标均与 ICO 对应帧逐像素一致 |
| 字体 | 未发现可导入的字体文件。[样式](../clients/desktop/src/ui/style.css)使用 Segoe UI、system-ui、Microsoft YaHei UI、Yu Gothic UI 和无衬线回退。浏览器实测中文使用 Microsoft YaHei UI，英文使用 Segoe UI 系列。无外部字体请求，包内不复制系统字体 |
| 授权与声明 | 负责人另行确认这三个图像文件可使用、改造、公开提交和随安装包分发，无额外署名要求。三件均按原字节引入。前端依赖的许可随构建写入 `dist/THIRD-PARTY.txt`。Rust 及安装工具的逐项分发审查仍待完成，安装包仅作本机验证 |

锁文件中桌面 npm 有 50 个非根条目，SDK 有 1 个，均有完整性值。Cargo 有 520 个带校验值的注册表条目，含其他平台的依赖。Node.js 22.24.0、npm 10.9.9、Rust MSVC 1.100.1、Windows SDK 10.0.26100.0 均在 x64 环境验证。Node 的 SQLite 警告限于测试，桌面实际数据库通过 SQLx 读写。

### 复现和验证边界

在 Windows x64 开发者 PowerShell 7 中从项目根目录运行 `./scripts/verify-client.ps1 -Package`。脚本分别执行 npm ci 和 npm test，按锁定版本测试 Rust，再将桌面生成的七组 SQL 事务交给 Rust 单独运行，最后构建 NSIS。首次运行需要访问公开依赖仓库及安装工具。省略 `-Package` 可仅验证编译和测试。各轮命令和最终提交见 #44 关联 PR。

| 检查 | 本地结果 |
| --- | --- |
| SDK | 26 项通过。覆盖好友 OpenAPI、错配及重放、WSS、分页、64 位整数、SQLite 事务、重复事件、隔离及重启恢复 |
| 桌面 | 17 项通过。含 3 项资源和文案、7 项认证与好友、7 项消息与同步。模拟 IPC 或网络边界，使用真实编解码和内存 SQLite |
| 原生 | 常规 5 项和单独执行的 `sdk_transactions` 通过。使用独立凭据测试槽位和临时数据库。验证凭据轮换与删除、配置、请求目标限制、账号分库、回滚、v3 建库和快照提交 |
| 界面抽查 | 临时无头 Edge 使用本地构建和模拟 IPC。中英文、960 × 700 与 1280 × 840、快捷键可用与不可用组合下，登录与注册 16 项、独立设置组件 8 项通过。未提交真实表单 |
| 打包 | 本地生成 x64 EXE 与 NSIS 安装包。安装、卸载、实际托盘、通知、快捷键冲突、完整离线重开和[六场景](acceptance.md)为 NOT_RUN |

另在隔离副本用临时 JUnit 测试调用桌面 Auth、FriendHttp 和 nativeFetch。测试只在 IPC 边界替换为内存凭据和回环 HTTP 转发。JDK 25.0.2、Maven 3.9.15、默认 Core 和 Gateway、正式两版 DDL 与隔离 PostgreSQL 下，12 项断言通过。覆盖注册两人、登录、资料、搜索、好友列表、首次 PUT 201、相同目标 PUT 200、刷新和退出 204。另查到 1 条好友关系和 4 条同步事件。首次沙箱编译遇到访问拒绝，正常权限下离线复测通过。该临时用例不计入 49 项，未经过 Caddy、TLS 或 WSS。

干净检出首轮打包时，Tauri 将 Cargo.toml 写为 LF，启用自动换行转换的 Windows 检出显示文件已修改，内容差异为空。仅在原生目录固定该文件使用 LF。打包时 CLI 提示静态运行库配置将弃用，当前构建成功。

本阶段服务固定为 `https://localhost:8443` 和 `wss://localhost:8443/v1/ws`。用户身份来自绑定会话。Windows 凭据槽位按服务、账号和会话区分，SQLite 按账号 UUID 分库。未确认发送保留原文和请求 ID。好友与会话通知各自读取完整快照，校验失败不提交本页游标。成员事件仍缺对象键，拒绝该页并保留进度。群快照适配待联调，未开放群写入界面。

[好友 HTTP 契约](../contracts/http/friends.openapi.json)已随 [#42](https://github.com/MilkyChocolate/PlugWorldIM/pull/42) 合入。[#45](https://github.com/MilkyChocolate/PlugWorldIM/pull/45) 已接入默认 Core 和 Gateway。消息事务及同步查询的完整联调仍受 #12、#14 和群接口进度约束。未改变后端或部署。

### 初次盘点记录

以下为 PW-01 的历史检查，代码和资源授权、桌面依赖及构建情况以上方 PW-04 实测为准。

| 本项目目标 | 核对结果 | 甲的后续处理与验证 |
| --- | --- | --- |
| `clients/desktop` 工程与界面 | React 18.3.1、React DOM 18.3.1、TypeScript 5.9.3、Tauri API 2.12.1、CLI 2.10.1。可定位账号、工作区、好友、群、会话、编辑器、主题和语言入口 | 按范围裁掉占位页，重查导航、翻译键及静态资源。构建脚本包含 tsc 和 Node 步骤，需验证最终安装版能从本地载入资源 |
| 桌面原生层与打包 | Cargo 锁定 Tauri 2.12.1、tauri-build 2.7.1、通知插件 2.5.1、全局快捷键插件 2.4.0。可定位托盘、NSIS 和图标配置 | 独立设置产品名、应用 ID 和安装路径。复查 CSP、命令权限和图标引用。测试安装、重启、通知拒绝、快捷键冲突和卸载 |
| 桌面凭据与历史 | keyring 3.6.3 启用 Windows 原生后端，SQLx / sqlx-sqlite 0.8.6。存在账号选择、SQLite 事务及回滚相关代码 | 隔离凭据命名空间、账号库目录与会话缓存。核查刷新凭据不落入 Web 存储、日志或普通配置。切换账号时验证旧连接和异步写入不会串号，离线重开只读本账号数据（AT-03） |
| `clients/shared/protocol-sdk` | TypeScript 5.9.3。可定位本地模型、Repository、群操作、消息帧、同步分页及错误处理。SDK 内 10 处静态相对导入未发现越界 | 先验证 SDK 独立编译，再核对桌面接入。对合法帧、畸形帧、未知错误、重复事件和缺口页分别验证，失败要显式上报 |
| 测试与 CI | 可定位 SQLite、重试、同步、群和读取失败样例，以及 Python、Node、PowerShell 验证入口 | 逐项确认测试依赖和夹具，去除固定机器路径及外部服务假设。真实库故障只在隔离环境注入。CI 目前只验证初始化 |

### 构建依赖与许可

- 两份 npm 锁文件均为 lockfileVersion 3。桌面有 7 个直接依赖（含开发依赖）和 23 个非根锁条目，SDK 各 1 个。未发现直接依赖使用本地路径或 Git 地址。两个包均标记 private，未声明 Node 引擎或包管理器版本。
- 桌面静态相对导入中有 17 处跨到 SDK 的 7 个模块，导入写作 `.js`，均能对应到 TypeScript 源文件。测试中另有 13 处相对导入指向 8 个待生成的 JavaScript 文件。迁移时同时核对 TypeScript 编译范围、输出目录和测试入口，禁止复制旧构建目录补缺。
- 待获准并在本项目建立工程后，用 Node 22 在 SDK、桌面目录依次运行 `npm ci`、`npm run build`。核对输出后再执行对应测试。在含 Cargo.toml 的目录运行 `cargo test --locked`，最后验证 Tauri 安装包。以上均为待验证步骤。
- Cargo.lock 含 521 个包条目，未发现 Git 来源条目。直接引用的 reqwest 锁定为 0.12.28。需另查各 crate 的版权声明、许可证、启用特性与 Windows 分发依赖。

| 类别 | 静态证据 | 导入前的缺项 |
| --- | --- | --- |
| 桌面、SDK 代码与测试 | 两份 package.json 和 Cargo.toml 未见许可声明。检查组件目录、上级目录、组件说明和所列文本，未取得明确复用与分发条款 | UNKNOWN。负责人提供覆盖改造、公开提交和安装包分发的授权与必要署名，甲逐项复核 |
| 第三方依赖 | 桌面 npm 非根条目中 MIT 9 个、Apache-2.0 1 个、Apache-2.0 OR MIT 13 个。SDK 的 1 个为 Apache-2.0 | 锁文件只提供元数据。甲核对实际分发的依赖、许可原文和 NOTICE，含 Rust、原生插件和安装工具。尚未完成逐组件审查 |
| 图像与字体 | 核到 3 个图片条目，其中 2 个匹配安装图标配置。组件目录未见常见字体文件 | 未核实权属或署名。甲取得图标与界面素材授权，或换用可证明权属的资源。另查 CSS 与运行时字体依赖 |

### 本机 Windows 构建条件 · 2026-12-13

以下检查仅反映甲的 Windows x64 环境。未运行候选源码，未安装或切换系统工具链。

| 依赖 | 检查及结论 |
| --- | --- |
| Node 与 npm | `node.exe --version` 为 24.16.0，`npm.cmd --version` 为 11.13.0。计划使用的 Node 22 未验证，不能据此推断锁文件可复现 |
| Rust MSVC | `Get-Command` 在当前 PATH 未找到 `rustc.exe`、`cargo.exe` 或 `rustup.exe`。需先提供可用的 Windows x64 MSVC Rust 工具链并核对版本，再验证 Cargo 锁文件 |
| MSVC 与 Windows SDK | 用 `vswhere` 定位 x64 编译器 19.52.37029.0。检测到 SDK 10.0.22621.0 和 10.0.26100.0 的头文件与 x64 库。使用后者在临时目录运行 `cl /nologo /W4 /WX /MT check.cpp /link /MACHINE:X64 kernel32.lib`，编译链接退出 0。最小程序检查 64 位指针和 `GetCurrentProcessId()`，运行退出 0 |
| WebView2 | EdgeUpdate 注册信息显示运行时 158.0.4370.61。窗口创建、离线资源加载和安装版启动 NOT_RUN |

## 甲的接口确认 · 2026-12-13

甲按下列约定规划桌面和 SDK。确认范围限客户端的输入、判定与失败处理，当时实际接线、SQLite 事务和[六场景验收](acceptance.md)均为 NOT_RUN。

### 乙 · 桌面鉴权和旧会话

按 [#2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2) 和已合入的 [#33](https://github.com/MilkyChocolate/PlugWorldIM/pull/33) 复核。甲确认以下字段与重连行为，依据为[服务说明](../backend/java/README.md)和 [Gateway](../backend/java/src/main/java/io/github/milkychocolate/plugworldim/gateway/Gateway.java)。

- 通过 POST `/v1/auth/{register,login,refresh/native,logout}` 注册、登录、刷新和退出。注册传 `username`、`password`、`displayName`，HTTP 201 时读取 `user`。用 HTTPS Bearer 调用 GET `/v1/users/me` 读取 `user`、GET `/v1/users/search` 读取 `users`。搜索只带一个 `username` 查询参数，失败不显示为空结果。
- HTTPS 登录和原生刷新均发送字符串 `protocolVersion="1"`、`clientType="DESKTOP"`、`deviceId`、`clientVersion`。登录另传 `username`、`password`，刷新另传 `refreshToken`。按 `session`、`tokens`、`replacedExistingSession` 读取结果。刷新凭据只进 Windows 安全存储，按账号串行刷新，轮换成功后替换旧凭据。退出成功为 HTTP 204。
- WSS 使用 `protocolVersion="1.0"`、`type`、UUID `requestId`、`payload` 四字段。连接 URL 不带查询参数。`auth.bind` 的 payload 仅传 `accessToken`。只在对应的 `auth.ack` 为 `bound` 且用户、会话、客户端类型和 `sessionEpoch` 均匹配后发送业务帧。断开重连使用新连接重新绑定。

| 输入或状态 | 桌面处理 |
| --- | --- |
| HTTP 401、拒绝回执或轮询关闭（`1008`）明确给出 `AUTH_TOKEN_EXPIRED` | 按当前账号串行刷新，无需等待特定关闭码。主动刷新与过期刷新成功后都要停用旧连接，新建连接并绑定新令牌。同一连接重复绑定会被拒绝 |
| 普通断线、心跳校验后直接断开，或只有关闭码而无明确原因 | 不据此提示登录被替换，不清除刷新凭据。重连后先核对账号和绑定结果，再恢复业务。尚无成功 ACK 的请求不能标记成功 |
| 当前会话收到 `session.revoked` | 从绑定连接确认账号，核对通知中的 `sessionId` 和 `reason`。只在 `REPLACED` 时提示新登录替换。对 `LOGOUT`、`REVOKED` 分别处理退出与失效 |
| 当前凭据返回 `AUTH_REFRESH_REVOKED`、`AUTH_SESSION_REVOKED` 或 `AUTH_SESSION_EPOCH_STALE` | 停止旧会话重试并提示重新登录，无需等待撤销通知。已被轮换的旧凭据返回错误时不能覆盖新凭据 |
| 旧连接迟到的关闭、绑定响应或撤销 | 仅当前连接的回调可改变连接状态。处理撤销时另行匹配当前会话，不能清除其他账号或新 `sessionId` 的凭据 |

甲在 `d1f9442` 的干净检出中，用 JDK 21.0.13.1 运行临时 Java 客户端。按 [OutboxAuthPostgresTest](../backend/java/src/test/java/io/github/milkychocolate/plugworldim/OutboxAuthPostgresTest.java) 在临时 PostgreSQL 执行两版正式 DDL，显式加载 `OutboxConfiguration` 并核对真实写入器。按 [AuthPostgresTest](../backend/java/src/test/java/io/github/milkychocolate/plugworldim/AuthPostgresTest.java) 启动本机 Gateway 并限制其查询权限。以下 12 项断言全部通过，退出 0。临时程序未纳入仓库的 65 项 Maven 测试。

1. 令测试访问令牌有效期为 5 秒，通过本机 HTTP 注册、登录，打开 WebSocket。检查首次绑定响应的请求 ID、用户、会话、类型和版本。
2. 等待到期，下一条通知直接是 `1008 / AUTH_TOKEN_EXPIRED`，此前没有撤销帧。
3. 带过期令牌查询 `/v1/users/me`，核对 HTTP 401 和 `error.code=AUTH_TOKEN_EXPIRED`。
4. 用过期令牌绑定新连接，收到 `rejected / AUTH_TOKEN_EXPIRED` 后连接关闭。
5. 通过原生刷新接口轮换凭据，核对会话不变、刷新凭据已变。
6. 再次提交旧刷新凭据，核对 HTTP 401 和 `error.code=AUTH_REFRESH_REVOKED`。
7. 在新连接绑定新令牌，核对响应仍对应当前会话。
8. 发送 `ping`，收到相同请求 ID 的 `pong`。
9. 在该连接再次绑定，收到 `rejected / VALIDATION_FAILED` 后连接关闭。
10. 重新建立连接，再从另一设备标识登录同一账号，核对 `replacedExistingSession=true`、会话 ID 变化及新连接绑定成功。
11. 在新连接绑定后读取旧连接的 `session.revoked`，核对旧会话 ID、`REPLACED` 和随后的关闭。新连接仍能正常收发心跳。
12. 用新会话退出，核对 HTTP 204 且响应体为空。新连接收到对应会话 ID 和 `LOGOUT` 后关闭。

此前在 `6df876f` 使用测试适配器时，记录写入 `test_revocations`，[Gateway 查询](../backend/java/src/main/resources/mappers/gateway/GatewaySessionMapper.xml)从 `user_sync_events` 读取不到原因，两次通知均为兜底值 `REVOKED`。换用真实写入器后，Gateway 轮询可从用户事件中读到具体原因。若通知重复到达，已处理会话不得重复清理或影响其他会话。

2026-12-14，甲在 [#38 初测候选 `b2f4566`](https://github.com/MilkyChocolate/PlugWorldIM/commit/b2f4566cb0dff51ec07171b61a3a9985a01dbea8) 和合并后的 main `88d25bd` 上移除临时程序对 `OutboxConfiguration` 的显式导入，核对默认 Core 确实加载 `TransactionalSessionOutbox`，以上 12 项再次通过。各轮均使用回环 HTTP/WS，未经过 NATS 或 Caddy。Windows 安全存储、界面提示、实际账号切换及 HTTPS/WSS 联调仍为 NOT_RUN。

### 丁 · SDK 对接答复

接受[丁的核对清单](ding-sdk-review.md)及 [WSS](wss.md)、[增量同步](sync.md)的客户端约定。

| 场景 | 甲确认的处理与待测边界 |
| --- | --- |
| 发送与重试 | `message.send` 的 payload 只传会话与 TEXT 内容，保留空白和换行，按 Unicode 码点校验 1–4096。发送者取自绑定会话。丢 ACK 后在同一账号和会话复用原 `requestId` 及原文。换账号不得重发。仅接受与当前连接已发出且尚未确认的请求和会话匹配的 `message.ack` 且 `status=committed`。重试须得到首次 `messageId`、`seq`、`createdAt`，冲突 `MESSAGE_REQUEST_CONFLICT` 必须显式失败 |
| 去重与事务 | ACK、`message.created` 和历史补拉按账号、会话和消息 ID 归并。乱序推送不跨越缺口推进连续序号。AT-04 核对消息、事件、界面各一条。AT-05 核对服务回滚、序号不变且无成功 ACK |
| 用户页 | POST `/v1/sync/user`，`syncVersion="1.0"`。起点为字符串 `"0"`。按账号原样保存和回传项目签发的游标，不解析、排序或自行签名。仅支持 `friend.changed`、`conversation.changed`、`membership.changed`。非空页的 `nextCursor` 对应末事件，空页保留输入游标且 `hasMore=false` |
| 会话页与精度 | POST `/v1/sync/conversation`，按账号和会话独立维护连续 `seq`。首次 `afterSeq=0`，下一页取已提交末序号。对 `seq`、`afterSeq`、`revision`、`sessionEpoch` 做无损整数编解码，不经过 JavaScript Number 舍入。往返验证至少覆盖 9007199254740993 和 9223372036854775807，线路上保留 JSON 整数类型 |
| 两种分页共同要求 | Bearer 鉴权。核对当前账号、请求类型对应的响应类型、`requestId` 及适用的会话 ID。每页最多 100 条，按 `hasMore` 拉到终止页。整页数据与相应进度同一 SQLite 事务提交。关联失败、未知事件、序号缺口、服务或写入错误均显式失败，不推进进度。重复页不重复落库。AT-06 重连后连续补齐三条，AT-03 切换账号不串读 |

### 好友与私聊 · 甲对 #23 的答复

甲已在 [#23](https://github.com/MilkyChocolate/PlugWorldIM/issues/23#issuecomment-7688725010) 确认客户端所需字段。以下是对[丙的提案](https://github.com/MilkyChocolate/PlugWorldIM/issues/23#issuecomment-7677343574)的接入意见。[#42](https://github.com/MilkyChocolate/PlugWorldIM/pull/42) 已合入好友事务核心与 HTTP 适配，[#45](https://github.com/MilkyChocolate/PlugWorldIM/pull/45) 已接入默认路由，安装版联调仍为 NOT_RUN。

| 请求或状态 | 甲侧处理 |
| --- | --- |
| GET `/v1/friends` | 只接收当前账号的全量列表，按 `username` 固定顺序、再按 `userId` 排序。每项读取 `user.userId`、`user.username`、`user.displayName` 及下述两个 ID。首版可不分页，不允许截断后冒充全量。只有完整成功响应可以替换缓存 |
| 好友标识 | `friendshipId` 可作为 `directConversationId` 的别名。两者在列表和回执中必须相同，客户端无需独立好友 UUID |
| PUT `/v1/friends/{friendUserId}` | 身份取自 Bearer，目标在路径中，无查询参数和请求体。校验 `normalizedPair.lowUserId/highUserId` 和 `memberUserIds` 均对应本人及目标两名不同用户。201 且 `created=true` 表示新建好友关系，允许复用已有合法 DIRECT。重放为 200 且 `created=false`，会话不变。回执丢失只对同账号、原目标重试 |
| 错误 | 400 / `VALIDATION_FAILED`、422 / `FRIEND_SELF_NOT_ALLOWED`、404 / `USER_NOT_FOUND` 和 409 / `FRIENDSHIP_STATE_CONFLICT` 分开处理。500、回执错配或读取失败显式报错，不能当作成功或空列表 |

首次 DIRECT 接受双方各收到 `friend.changed` 和 `conversation.changed`。前者触发完整好友列表刷新，后者触发可见会话快照刷新。只要能恢复该 DIRECT 的两名成员，就不要求额外产生 `membership.changed`。即使 `limit=1` 使两事件分属不同页，每页也能独立处理，不等待配对。可合并同页重复的快照请求，整页所需快照未拉齐时不提交该页。

### 群操作与成员快照

对 [#24](https://github.com/MilkyChocolate/PlugWorldIM/issues/24) 建群和 [#25](https://github.com/MilkyChocolate/PlugWorldIM/issues/25) 加人，同一操作重试保留原请求标识与目标，使用首次回执，冲突不显示为成功。甲按 `GET /v1/conversations` 的 `requestId`、`limit`、`hasMore` 和组合游标 `afterConversationId`、`afterMemberUserId` 对接。两项游标成对使用，快照进度与用户增量、历史补拉分开维护。

群操作待丙提供字段、目标规范化、冲突错误码、成员权限、快照排序及跨页样例。先按 AT-01 核对非成员 HTTP 403 和 WSS 均拒绝为 `AUTHORIZATION_DENIED`，无消息写入。再按 AT-02 邀请入群并核对私聊、发送者和顺序。

### 成员版本 · 甲对 #19 和 #24 的答复

甲已在 [#19](https://github.com/MilkyChocolate/PlugWorldIM/issues/19#issuecomment-7688727990) 和 [#24](https://github.com/MilkyChocolate/PlugWorldIM/issues/24#issuecomment-7688741673) 确认对象键。[数据库提案](../contracts/database/README.md)按会话和成员分别维护版本，[同步响应](sync.md)仍只有五个事件字段。建议丙保留业务载荷中的受影响成员 `userId`，由丁在授权范围内将其投影到 `events[i].userId`，与 `subjectId` 同级。以下为单个事件的字段示例，游标仅示意，最终响应位置待丁确认。

```json
{
  "eventId": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  "cursor": "opaque-cursor",
  "kind": "membership.changed",
  "subjectId": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
  "userId": "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
  "revision": 1
}
```

1. 用户增量以本次 HTTPS Bearer 对应的账号为准，无需预先绑定 WebSocket。按账号和 `eventId` 去重。好友事件的 `subjectId` 是 `directConversationId`，会话事件的是 `conversationId`。按账号、`kind` 和 `subjectId` 分别比较版本，即使同指一条私聊也互不覆盖。
2. 成员事件以会话为 `subjectId`，还需受影响成员的 `userId`，不能用接收账号代替。首次收到或 `revision` 严格增大时刷新可见成员快照，相同或更旧的版本不覆盖已有状态。同群 B 的版本 5 不阻止 C 的版本 1。仅凭标识不推断加入或退出。
3. 成员标识缺失或非法时明确拒绝整页。若改为纯快照失效通知，需要先确定该语义。不能自行降级。快照不完整、账号切换或写库失败均保留已提交的用户游标，条件恢复后从原游标重拉。写入时再次核对账号，把本页数据、版本、去重记录和进度在同一事务提交。

**临时契约实验。** 甲使用 Python 3.13.14 和 SQLite 3.50.4 验证以下 11 个用例，全部通过，退出 0。实验用临时库与构造事件，只模拟快照可用或失败，未执行实际 SDK、HTTP 快照请求或同步服务。

| 范围 | 输入与检查 |
| --- | --- |
| 对象隔离与去重（5） | 同群 B@5 和 C@1 都保留，B@2 不覆盖 B@5，同事件重投仅记一次，跨会话版本独立，跨账号去重和版本独立 |
| 分页和失败（5） | 同一 DIRECT 两种事件分两页分别提交，缺成员标识回滚，切换账号拒绝，快照失败后整页重试成功，进度表写入触发 SQLite 错误时数据、版本和去重记录一起回滚 |
| 整数精度（1） | `9007199254740993` 和 `9223372036854775807` 经 JSON 和 SQLite 往返无损，JavaScript 端仍待验证 |

## 2026-12-12 初检与复查

- 以 `git ls-remote --symref origin HEAD` 和 `git ls-tree -r --name-only HEAD` 核对项目基线，均退出 0。远端 main 的 [Bootstrap](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/48962822249) 两个检查步骤均成功。
- 本地 `git check-ignore -v` 退出 0，`git ls-files --error-unmatch` 对该入口退出 1，符合未跟踪预期。本机文件未设置只读属性，本轮仅以只读方式访问。固定版本只读核验中，83 项均为普通文件。80 项文本首次读取有 2 项失败，重试后全部核到，另 3 项图片只核对引用。补查时一次目录请求失败，改为按组件查询后成功。只做静态检查，未导入或执行候选代码。
- Windows x64。以下版本只描述本机，非团队统一安装状态。

| 核验命令或方法 | 结果 |
| --- | --- |
| `node --version`、`npm.cmd --version`、`git --version` | 均退出 0，依次为 24.16.0、11.13.0、2.52.0.windows.1。默认 Node 偏离项目要求的 22 |
| `where.exe` 分别查 rustc、cargo、rustup、makensis、cl、msbuild | 各退出 1。当前 PATH 未找到，待配置 Rust MSVC 与核对 NSIS 获取方式。cl、msbuild 尚未在开发者终端验证 |
| vswhere 查 VC.Tools.x86.x64，并检查 Windows Kits 和 EdgeUpdate 注册表及文件 | 探测退出 0。可见 MSVC x64 和链接器、SDK 10.0.22621.0 与 10.0.26100.0、WebView2 158.0.4370.61。未编译或启动 WebView |

对 GitHub 的 main 干净克隆复核，HEAD 为 `0ddf8d4`，无本地迁移入口。从克隆根目录分别执行以下命令。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-bootstrap.ps1
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/verify-bootstrap.ps1
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/test-bootstrap.ps1
```

首次验证因沙箱无法读取 Git 全局忽略文件退出 1。临时指定 NUL 时隔离仓库的 git add 失败，自测退出 1。使用正常 Git 环境复测，Windows PowerShell 5.1 和 PowerShell 7.7 的四条命令均退出 0，各通过同一组 15 个隔离断言。未更改全局配置。候选分支的检查和回退方法见 [#9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) 关联的 [PR #10](https://github.com/MilkyChocolate/PlugWorldIM/pull/10)。
