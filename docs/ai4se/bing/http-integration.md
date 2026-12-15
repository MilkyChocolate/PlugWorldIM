# HTTP 文档与集成验收 #26

日期：2026-12-15；负责人：丙（MilkyChocolate）；AI 工具：Codex，实际模型未知。一个执行代理实现、自测，主代理管理 Git/PR 并验收；不代表其他成员独立批准。

## 需求与规划

用户实际要求：“没有没合的了吧？那就直接开始派发下一项任务与 draft pr 了。别忘了维护 ai4se”。基准 main 6f4e1a0；认领和依赖以 [#26](https://github.com/MilkyChocolate/PlugWorldIM/issues/26) 为准。

AI 建议先交实际本地 Swagger UI、准确契约和静态路由，再补真实 HTTPS 统一验收。负责人授权派工和建 Draft；未授权跳过真实测试或把同步缺项记为完成。

## 实现与取舍

检查当前 GroupsHttp/SocialHttp 与 OpenAPI 后，修正过时的默认路由未注册、创建不写成员事件描述，明确群操作同事务写 user_sync_events。保留现有业务语义，未改 Java、Mapper、客户端或其他负责人的同步契约。

Swagger UI 固定官方 npm swagger-ui-dist 5.36.0，核验包完整性并保留许可/第三方声明；运行时不依赖 CDN。Caddy 仅挂载专用 UI 目录和两份独立契约。页面固定本地文档、禁用外部验证及持久授权，并限制实际请求为当前 HTTPS 同源。

requestId 按是否解析绑定区分；绑定前拒绝产生跟踪 UUID，绑定后回显操作 UUID。AI 没采用所有 400/401 必须回显的错误断言。旧事件失权和最终 Sync 分页仍按 #14 实际交付追踪。

## 测试、失败与复测

首次 npm 元数据查询因默认缓存目录不可写退出 1；改用独立 TEMP 缓存后退出 0。选定资源从官方 registry 获取，固定 SHA-512，恢复资源脚本退出 0；未运行包脚本。

主代理以独立临时静态映射和实际 Edge headless/CDP 渲染页面：默认 Friends 显示 2 项操作，切换 Groups 后显示 3 项操作，两份标题匹配，退出 0。该检查只证明本地页面可渲染和切换，不冒充 HTTPS/Caddy 或接口调用验收。主代理通过标准输入执行 `node --check` 检查 app.js，退出 0；避免受 Windows 祖先目录权限影响的按路径解析。

主代理复核发现群文档原绝对服务器地址会使随机端口下的请求被同源拦截，已采用相对 `/` 服务器地址，不在前端改写到任意外部地址。真实 HTTPS 集成与最终候选复测仍 NOT_RUN。不得把此前 #22 八项部署验收或团队 Java 248 项当作本任务结果。

第三方 bundle 的许可声明原文含 4 行行尾空白，保留其原始内容和资源摘要；自有文件的差异空白检查通过，不把第三方声明改成不同字节。首阶段仓库基础检查通过，266 个索引路径；后续专项测试由同一 Draft 继续交付。

首提交后 main 合入甲的原生安装证据 PR #73（仅甲侧文档），主代理将个人分支从 6f4e1a0 同步到 6cdba7b，无冲突，基础检查 267 路径通过，创建 [Draft PR #74](https://github.com/MilkyChocolate/PlugWorldIM/pull/74)。测试草稿由主代理暂存后原样恢复，未覆盖其他成员文件。

执行代理交付 4 项契约/资源测试和 6 项真实 HTTPS 测试及统一入口。主代理独立运行 `python tests/http/test_contracts.py`，4/4 PASS，退出 0，0.042 秒，包括错误响应负控；真实 HTTPS 六项尚 NOT_RUN，不能把静态四项当作集成通过。审查时修正 C 入群前已有 DIRECT 的测试预期，改为“不包含目标群”；另修正文档添加自身为 422。这些是运行前自查修正，不伪称产品失败复现。

随后主代理从候选 1f9dcc3 的干净 Git 归档运行统一入口：静态 4/4 通过；HTTPS 六项实际执行、两项失败，164.433 秒，退出 1，隔离资源清理成功。`/docs` 实际返回空 200 而不是 308；按 [Caddy 官方 redir 语法](https://caddyserver.com/docs/caddyfile/directives/redir)补显式 `*`，实际隔离 `caddy adapt` 确认仅匹配外层 `/docs` 并输出 308 和 `/docs/` Location，未放宽测试预期。

另一失败发生在停数据库后：Gateway 向 Core 的 10 秒请求超时先于 Core 数据库失败响应，客户端收到非规范 500，缺少测试原先假定的业务 `Cache-Control`。私有日志确认这是上游超时，不是 Gateway 自身数据库核验。保留业务拒绝的严格 schema/no-store/requestId 断言；基础设施故障单独核对显式 5xx、无成功结果/凭据/堆栈泄漏，以及恢复后保留原操作身份重试、只有一个回执和原事件。OpenAPI 与用法说明据实区分规范业务错误和无法确认的传输失败，不编造统一错误结构，不修改乙 Java。修正后完整六项复测待实际结果。

主代理另在 main 6f4e1a0 干净归档执行原八项部署基线，8/8 PASS、退出 0、800.656 秒；包含真实新镜像构建内自包含测试 63 项（不是完整 Java 回归），Core/Gateway 同镜像 `sha256:48c247d01367a350d67b7c9b51af394ea89d4dada2c38dc634b4239b6ee50978`。基线资源已清理；后续 main 6cdba7b 仅甲侧文档变化。此结果不累计为本任务新增六项通过。

修复候选 `adc5c69e4833821f927ab3b1665b083926a0eb2f` 的干净 Git 归档完整复跑统一入口：静态 4/4 PASS（0.041 秒），真实 HTTPS 6/6 PASS（177.282 秒），退出 0，无失败、错误或跳过，资源清理成功。两项原失败场景均保留并通过；还核对响应与 OpenAPI、双向并发唯一私聊、群重放/冲突/授权及事件计数、完整分页、requestId 绑定，以及数据库恢复后原请求仅一份回执。镜像复用上述已实测构建缓存，不重复累计 63 项。隔离测试 CA SHA-256 为 `e2507cec4884e0df81f3aba8ff7d68565efaecb2a2639e775e0c34bd1ec5a98a`，项目已清理，该指纹不能用于后续部署。

浏览器补验在同一隔离 HTTPS 部署进行：先由 Python 使用当前 CA 校验叶证书，再将其公钥摘要固定到临时 Edge profile；没有安装系统信任或使用全局忽略证书错误。实际 Swagger Try it out 请求 `/v1/friends` 收到 200；首次自动等待错误选中响应表头而超时，重新检查脱敏网络状态确认请求成功，页面无错误。此前本地文档切换也通过；HTTPS 浏览器切换到群文档未在此补验单独重跑，不冒充所有安装版浏览器场景完成。

修复候选 Bootstrap 与 Java CI 均成功，基础 272 索引路径通过。后续只补验证记录与历史证据索引，不改变已测运行输入；最终 head 的 CI 在 PR 单独核对。PR #74 保持 Draft，#26 未关闭，尚未合并或在合并后的 main 复测；#14 的失权旧事件/读侧交付继续按 Issue 跟踪。

## 鉴权文档续作（2026-12-15）

负责人要求继续 #26，主代理安排一个执行代理整理鉴权 OpenAPI 并接入现有本地 Swagger；主代理管理 Git、分支、PR 和最终验收。实现提示要求“以当前实现为准”“只新增鉴权文档/本地资源白名单挂载/对应真实测试，不改任何 Java、SDK、sync 契约”，并明确实际 Docker HTTPS 由主代理统一执行。

执行代理逐项核对当前 CoreAuth、AuthService、Tokens、Config、Gateway 和鉴权测试，新增独立 auth.openapi.json：六项操作覆盖注册、登录、原生刷新、退出、资料和精确搜索。AI 依据代码纠正了旧用法中“登录返回 user.userId”的说法，实际为 session.userId；refresh 仅轮换 refresh、不修改 session epoch，旧的未过期 access 继续有效，同秒 access 字符串可能相同，测试不强求不同。退出为无 body 的 204，重复退出拒绝，不伪装成幂等 204。

实现中自查并经主代理同时核对发现：超过 65536 字节的请求会由 Gateway 先返回空 413，不是 CoreAuth 的规范 400。静态契约与真实 HTTPS 测试据此区分网关早期拒绝、规范业务拒绝和不保证 JSON/header 的基础设施 5xx，没有为通过测试修改 Java。错误 requestId 为服务端新跟踪 UUID，无客户端操作身份；不能复用 Groups 的绑定回显断言。未对未实现的 query/body 拒绝规则作出承诺。

Swagger 增加固定的鉴权文档选项、精确 Caddy 路由及单文件只读挂载，保留原本的同源限制、禁用外部 validator 和持久授权设置；没有扩大为整个仓库静态服务。新增 HTTPS 用例使用独立临时账号，避免替换好友/群验收账号的会话。覆盖精确搜索、错误设备、refresh 一次性重放、登录替换、旧 access 状态、退出、请求字段及 413 边界；不宣称测试了实际 access 到期等待、完整同步或安装版客户端。

执行代理实际运行 `python tests/http/test_contracts.py`：5/5 PASS，退出 0，0.066 秒；运行 `python -m py_compile tests/http/test_https_integration.py tests/http/contract_support.py tests/http/test_contracts.py`：退出 0。该语法检查不运行任何服务。新增 HTTPS 八项、浏览器三文档切换及鉴权 Try it out 由主代理后续从干净候选统一运行，目前均为 NOT_RUN；乙的字段/错误边界复核尚待回执。既有 main 的好友/群六项历史成功不累计为本轮鉴权通过。

主代理追加自查发现用户名 JSON Schema 的 `$` 可能在末尾换行之前匹配，与 Java 完整匹配边界不同；改用跨 ECMAScript/Python 的绝对结尾负向前瞻，同时补静态与真实 HTTPS 的末尾换行拒绝用例。修正后静态 5/5 PASS（0.072 秒），退出 0；该新增 HTTPS 负例仍待执行，不将自查发现写成已复现的服务端缺陷。首候选 df6cc27 的 Java 与 Bootstrap CI 均成功，后续修正候选仍需回读 CI。

### 主代理实际验收与收口

[Draft PR #80](https://github.com/MilkyChocolate/PlugWorldIM/pull/80)，个人分支 feat/pw-05-auth-openapi，基准 main f43bb81。首提交 df6cc27 后 fetch/rebase 无冲突；该候选的统一入口静态 5/5（0.080 秒）、HTTPS 8/8（485.203 秒）通过，退出 0，资源清理完成。先前 NOT_RUN 在实际执行后更新，不用历史好友群结果替代鉴权测试。

用户名边界修正后的实现候选 `e96d4af482af9cc265021b76d9337c0364961dab` 重新从干净 Git 归档完整运行 `powershell -NoProfile -File scripts/verify-social-groups-http.ps1`：静态 5/5 PASS（0.065 秒）、真实 HTTPS 8/8 PASS（250.851 秒），退出 0，无失败/错误/跳过。覆盖 OpenAPI 实际响应、两份原业务回归及新增鉴权生命周期/拒绝场景，包括用户名末尾换行拒绝。隔离容器、卷和网络均已清理。两轮不累计为不同用例数量。

本轮真实构建新 Java 镜像 `sha256:ccd2046edb8b99fb8c530090a071bf2f7a4b3e16e0ee9aba2ca7c3acbbdc1bf5`；镜像内自包含 63 项通过，不称完整 Java 回归。Maven 依赖下载耗时较长，构建成功，没有将等待解释为测试失败；后续候选验收复用同一镜像缓存，不重复累计 63 项。e96d4af 的 [Java CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49496994376) 和 [Bootstrap CI](https://github.com/MilkyChocolate/PlugWorldIM/actions/runs/49496994425) 均成功，root 未在本机另外执行完整 Java 套件。

另在 e96d4af 的独立六服务部署中，用临时 Edge headless/CDP 验证 HTTPS 下 Friends → Groups → Authentication，分别 2/3/6 项操作；实际点击鉴权的 Try it out/Execute，GET /v1/users/me 返回 200。先以当前项目 CA 校验叶证书，再将公钥摘要固定到临时浏览器 profile；未安装系统信任或全局忽略证书错误。关闭操作区域后截图，主代理已查看，没有将凭据或原始截图提交。浏览器测试项目已清理。

浏览器前两次私有验收脚本分别因 CSS 属性引号转义错误、点击摘要容器而非展开按钮失败；三文档切换当时已成功，但未记为完整 Try it out 通过。按实际 DOM 精确定位路径并点击 summary-control 后重跑通过。只修正未跟踪的验收脚本，没有为自动化通过修改产品。

最终只补本阶段实测记录与索引，运行输入仍是 e96d4af；最终 head 的 CI 与自查在 PR 回读。root 已复核授权、状态码、输入/输出及静态目录隔离，属于 GPT 辅助作者自查。已在 PR 给乙实际契约链接和核对项，尚未收到确认，保持 Draft；未合并/main 复测，#26/#18 不关闭。同步正式文档与失权/历史边界仍按 #14 追踪。

### 契约回执与主线同步

乙已在 [PR #80 的回复](https://github.com/MilkyChocolate/PlugWorldIM/pull/80#issuecomment-7728956902)逐项对照 a1ef056 的 CoreAuth/AuthService 与六项 OpenAPI，确认字段、状态、错误及凭据边界一致，无需修改契约；乙明确只做静态复核，没有重复执行 HTTPS 或浏览器测试。不将此回复称为独立验收或作者正式批准。前文“乙待回执”为当时历史状态，本项现已解除。

随后 main 合入甲 [PR #82](https://github.com/MilkyChocolate/PlugWorldIM/pull/82)，到达 6931740：仅修改桌面 workspace.ts、群测试及甲的桌面记录。root 将本个人分支无冲突 rebase；三项原提交的 range-diff 全部等价，Java、contracts/http、deploy、Swagger页面、tests/http及统一验收脚本与原已测版本逐文件差异为空。没有更改他人文档或桌面实现。rebase后静态5/5 PASS（0.065秒）、Bootstrap283路径通过；本轮未重跑Docker HTTPS或浏览器，沿用相同运行输入的e96d4af实测，不把旧提交CI写成新提交已通过。最后仅更新乙回执与本记录，重写后的最终head CI在PR单独回读。

负责人要求集中交接丁的剩余工作，root已在 [#14具体评论](https://github.com/MilkyChocolate/PlugWorldIM/issues/14#issuecomment-7729042133) @丁，明确先回复失权正式事件形状、首次/重新入群历史可读范围，后续交生产查询、稳定前缀并发证据与正式同步OpenAPI；甲、丙已有答复不再笼统记为等待初步方案。没有接管丁的实现或修改同步协议。

## 交付

提交与 Draft PR 由主代理补充到 #26；尚未合并，#26 未完成。用法与英文演示见 [HTTP 文档](../../http.md)。后续补实际命令、退出码、测试数、失败及复测；私密配置、证书、原始日志不作为公开证据上传。

## 同步文档接入（#26）

正式同步 OpenAPI 由丁随 [#85](https://github.com/MilkyChocolate/PlugWorldIM/pull/85) 合入 main 8d70c3a，甲乙丙丁已确认 sync 1.0、完整群历史权限与高级失权功能延期。AI 辅助核对正式契约与现有 Swagger/Caddy/Compose、HTTP 验证入口，按最小范围准备接入修改：固定第四份本地文档、精确静态路由与单文件只读挂载，沿用同源请求及非持久授权设置，不修改同步契约、Java 或 SDK。

静态检查扩展至同步文档、两个 POST 请求 schema 与 Bearer；HTTPS 用例复用隔离六服务和真实 WSS 发送，覆盖用户游标、会话历史分页、跨账号游标拒绝、入群前拒绝/入群后完整历史及错误映射。测试与用法交付给组长统一联调，具体结果由统一联调记录提供。
