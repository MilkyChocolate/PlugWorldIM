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

## 甲的接口确认 · 2026-12-13

甲按下列约定规划桌面和 SDK。确认范围限客户端的输入、判定与失败处理，实际接线、SQLite 事务和[六场景验收](acceptance.md)均为 NOT_RUN。

### 乙 · 桌面鉴权和旧会话

已核对 [#2](https://github.com/MilkyChocolate/PlugWorldIM/issues/2) 与 [#29 的候选实现](https://github.com/MilkyChocolate/PlugWorldIM/tree/6773683c6730267199bbef761948e33bbd67806a/backend/java)。甲接受以下字段和版本约定。

- 通过 POST `/v1/auth/{register,login,refresh/native,logout}` 注册、登录、刷新和退出。注册传 `username`、`password`、`displayName`，HTTP 201 时读取 `user`。用 HTTPS Bearer 调用 GET `/v1/users/me` 读取 `user`、GET `/v1/users/search` 读取 `users`。搜索只带一个 `username` 查询参数，失败不显示为空结果。
- HTTPS 登录和原生刷新均发送字符串 `protocolVersion="1"`、`clientType="DESKTOP"`、`deviceId`、`clientVersion`。登录另传 `username`、`password`，刷新另传 `refreshToken`。按 `session`、`tokens`、`replacedExistingSession` 读取结果。刷新凭据只进 Windows 安全存储，按账号串行刷新，轮换成功后替换旧凭据。退出成功为 HTTP 204。
- WSS 使用 `protocolVersion="1.0"`、`type`、UUID `requestId`、`payload` 四字段。连接 URL 不带查询参数。`auth.bind` 的 payload 仅传 `accessToken`。只在对应的 `auth.ack` 为 `bound` 且用户、会话、客户端类型和 `sessionEpoch` 均匹配后发送业务帧。断开重连使用新连接重新绑定。
- 过期时尝试刷新。刷新凭据被撤销、会话版本过旧或收到当前会话的撤销通知时，停止旧连接重试并提示重新登录。只有明确的 `REPLACED` 才提示已被新登录替换，`LOGOUT`、`REVOKED` 分开处理。旧会话的迟到通知不得清除新会话。待乙确认刷新后的换连接时机和过期时无撤销记录的提示语义。#29 对已绑定的消息发送尚未接入成功回执，断开不能视为发送成功。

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
