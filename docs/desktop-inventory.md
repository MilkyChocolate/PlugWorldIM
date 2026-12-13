# PW-01 · 桌面与协议 SDK 核验

2026-12-12 初检，2026-12-13 更新 · 甲（nilesthump） · [总任务 #9](https://github.com/MilkyChocolate/PlugWorldIM/issues/9) · 丁已[核对 SDK 盘点](ding-sdk-review.md)。

**只读盘点完成，导入与独立构建 BLOCKED。** 本项目基线 `0ddf8d4` 的 18 个索引文件中没有客户端、产品清单或锁文件。下列内容是对候选材料的静态核对。桌面和 SDK 的编译、测试及安装为 NOT_RUN，客户端测试数为 0。主线 Java 组件的复测见[全组汇总](inventory.md)。

## 哪些材料需要保留或改造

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

甲按下列约定规划桌面和 SDK。确认范围限客户端的输入、判定与失败处理，实际接线、SQLite 事务和[六场景验收](acceptance.md)均为 NOT_RUN。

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

本轮实际传输使用回环 HTTP/WS。默认 Core 入口、NATS 推送、Windows 安全存储、桌面提示、账号切换竞态和 Caddy TLS 联调仍为 NOT_RUN。

### 丁 · SDK 对接答复

接受[丁的核对清单](ding-sdk-review.md)及 [WSS](wss.md)、[增量同步](sync.md)的客户端约定。

| 场景 | 甲确认的处理与待测边界 |
| --- | --- |
| 发送与重试 | `message.send` 的 payload 只传会话与 TEXT 内容，保留空白和换行，按 Unicode 码点校验 1–4096。发送者取自绑定会话。丢 ACK 后在同一账号和会话复用原 `requestId` 及原文。换账号不得重发。仅接受与在途请求和会话匹配的 `message.ack` 且 `status=committed`。重试须得到首次 `messageId`、`seq`、`createdAt`，冲突 `MESSAGE_REQUEST_CONFLICT` 必须显式失败 |
| 去重与事务 | ACK、`message.created` 和历史补拉按账号、会话和消息 ID 归并。乱序推送不跨越缺口推进连续序号。AT-04 核对消息、事件、界面各一条。AT-05 核对服务回滚、序号不变且无成功 ACK |
| 用户页 | POST `/v1/sync/user`，`syncVersion="1.0"`。起点为字符串 `"0"`。按账号原样保存和回传项目签发的游标，不解析、排序或自行签名。仅支持 `friend.changed`、`conversation.changed`、`membership.changed`。非空页的 `nextCursor` 对应末事件，空页保留输入游标且 `hasMore=false` |
| 会话页与精度 | POST `/v1/sync/conversation`，按账号和会话独立维护连续 `seq`。首次 `afterSeq=0`，下一页取已提交末序号。对 `seq`、`afterSeq`、`revision`、`sessionEpoch` 做无损整数编解码，不经过 JavaScript Number 舍入。往返验证至少覆盖 9007199254740993 和 9223372036854775807，线路上保留 JSON 整数类型 |
| 两种分页共同要求 | Bearer 鉴权。核对当前账号、请求类型对应的响应类型、`requestId` 及适用的会话 ID。每页最多 100 条，按 `hasMore` 拉到终止页。整页数据与相应进度同一 SQLite 事务提交。关联失败、未知事件、序号缺口、服务或写入错误均显式失败，不推进进度。重复页不重复落库。AT-06 重连后连续补齐三条，AT-03 切换账号不串读 |

### 丙 · HTTP 与成员快照

甲接受 [#23](https://github.com/MilkyChocolate/PlugWorldIM/issues/23) 的双向唯一私聊要求。对 [#24](https://github.com/MilkyChocolate/PlugWorldIM/issues/24) 建群和 [#25](https://github.com/MilkyChocolate/PlugWorldIM/issues/25) 加人，同一操作重试保留原请求标识与目标，使用首次回执，冲突不显示为成功。甲按 `GET /v1/conversations` 的 `requestId`、`limit`、`hasMore` 和组合游标 `afterConversationId`、`afterMemberUserId` 对接。两项游标成对使用，快照进度与用户增量、历史补拉分开维护。

待丙提供字段、目标规范化、冲突错误码、成员权限、快照排序及跨页样例。先按 AT-01 核对非成员 HTTP 403 和 WSS 均拒绝为 `AUTHORIZATION_DENIED`，无消息写入。再按 AT-02 邀请入群并核对私聊、发送者和顺序。

### 丙、丁 · 事件版本与成员标识待确认

按 [#34 合入的事件提案](https://github.com/MilkyChocolate/PlugWorldIM/blob/a4724518bd7cb7a8d1e328e5485c3f778b1d9ee4/contracts/database/README.md#L236-L248)，甲接受按账号和事件种类隔离版本。好友变更的 `subjectId` 指私聊会话，普通会话变更指对应会话。即使两者 UUID 相同也分别比较 `revision`。同一事件按账号和 `eventId` 去重，重放无变化不产生新版本。

**成员事件缺少区分成员的字段。** 草案按会话与成员分别维护版本，[用户增量响应](sync.md)只列出 `eventId`、`cursor`、`kind`、`subjectId` 和 `revision`。例如同一群内 B 的版本 5 先到，C 的版本 1 后到，若只按群比较就会错丢 C 的更新。`eventId` 可区分不同事件并识别同一事件的重投，但不能指明变更的是哪名成员。

- 建议丙和丁确认 `membership.changed` 在授权范围内携带受影响成员的 `userId`，并明确响应字段位置。客户端按当前账号、事件种类、会话和受影响成员比较版本。接收账号不能代替受影响成员。
- 若响应只允许通知快照失效，需约定重新拉取可见成员快照的时机及失败恢复。客户端不能据此直接更新某个成员。在语义未确认时，遇到无法应用的事件应明确失败并保留原进度。

联调时需覆盖同群不同成员版本交错、不同事件种类共用会话 ID、重复事件、缺少成员标识和切换账号。以上为甲的接入建议，未修改丙的生产逻辑或丁的同步契约，运行验证 NOT_RUN。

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
