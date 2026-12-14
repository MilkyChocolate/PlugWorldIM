# 六服务部署集成验收 #22

日期：2026-12-14。负责人：丙（MilkyChocolate）；AI 工具：Codex，具体模型未核验，记为未知。本页只记录本项目实现与实际验证，不替代 GitHub Issue 的交付清单。

## 需求与规划

真实用户提示包括“好，那我们开始吧”“别忘了维护ai4se”。此前负责人要求由主代理管理分支、派子代理实现并自行验收。主代理将本轮限定为 #22：独立镜像构建、正式迁移与身份、可信 HTTPS/WSS、自动撤销发布和 NATS 故障恢复、停止/重启与卷保留，以及 Windows 信任交接。

AI 建议复用已有 `backend/java/verify-deployment.py`，新增隔离 Compose 验收套件，而不是复制业务检查或使用宿主 JAR 绕过 Dockerfile。主代理明确要求：同镜像双角色，必须同时核对数据库 `published_at` 与 NATS 流量，不能把 Gateway 数据库轮询关闭连接当作 NATS 发送成功；健康探针未交付不能臆造；只清理唯一测试项目。

## 实现与取舍

实现入口为 `scripts/verify-deploy-integration.ps1` 与 `tests/deploy/test_deploy_integration.py`，只操作随机项目、端口与临时配置。先真实构建 Java 和迁移镜像，Core/Gateway 复用相同 Java 镜像并核对镜像 ID；完整业务验收调用现有脚本。故障注入只修改临时 Compose override，保留正式迁移制品。清理前核对容器、卷和网络的项目标签。

原 Compose 默认停止等待 10 秒短于 Core 发布器默认 15 秒停止期限。AI 提议 75 秒可配置预算，文档明确当前 Spring 默认阶段预算和余量，避免声称涵盖任意自定义阶段。验收拒绝过小预算；正常 SIGTERM 的 143/0 与没有 OOM 只证明终止表现，不冒充正在执行批次的连接关闭顺序证据。

主代理复核后要求：自动发布前等待旧事件积压清空；NATS 恢复时对标记和流量分别等待，减少时序脆弱；依赖检查直接导入同步 WebSocket API；业务脚本检查不重复统计为独立测试。已据此调整。

安全复核还发现，宿主环境中的 `PWIM_LOCAL_DIR`、`PWIM_HTTPS_PORT` 优先于 Compose 的 env 文件，唯一项目名并不能防止误挂已有凭据目录。执行 Docker 时已显式强制本次临时配置和随机端口，清除 Compose 文件/项目/配置继承，并核对实际渲染后的应用挂载与端口。耗时构建输出直接写入临时私有日志，失败和超时不上传原始输出；缺失或失败仍明确返回失败。

## 测试、失败与复测

- 主代理运行原 `verify-deploy-config.ps1 -OfflineOnly`：2 项通过，退出码 0。这只验证配置生成和安全路径，不是容器验收。
- 新套件首次运行预检失败：Compose 将 `75s` 规范化成 `1m15s`，过于严格的秒格式校验拒绝有效预算；执行产品测试数为 0。已改为解析组合单位，清理成功。保留这一失败，不计为通过。
- `python -m py_compile tests/deploy/test_deploy_integration.py`：通过，退出码 0；只证明 Python 语法可编译。
- 最终主代理独立验收：候选 `5175443627594dacb3470d1bada2ef4021835a2c` 的干净 Git 归档，仅含 241 个受跟踪文件。在该目录执行 `powershell -NoProfile -File scripts/verify-deploy-integration.ps1`，退出 0，6 项全部通过，无失败、错误或跳过，耗时 163.623 秒。内部复用业务检查，不另加测试数。

主代理从公开候选的干净归档进行独立复验：首次真实构建被 DockerHub manifest HEAD 的 EOF 中断，产品测试 0 项，退出码 1，清理成功；只对这个明确瞬时故障重试一次。重试的 Dockerfile 构建成功，镜像内自包含测试 62 项通过（不是完整 Java 回归），但正式 migrate 容器退出 1，产品测试仍为 0。原脚本只保存 Compose 启动进度，清理后无法回读迁移容器的实际原因；这是诊断材料缺口。按主代理要求，新增清理前保存本项目容器日志、Compose 状态和逐容器状态到临时私有文件；即使 setup/up 失败也收集，不公开原始日志，不绕过失败迁移。以下记录随后确认的根因。

诊断候选 `1669a6d` 的再次干净复验保留了实证：2026-12-14 UTC 临时 PostgreSQL 在 `14:51:36.006` ready、`36.137` 开始关闭；迁移容器 `36.561` 启动、`37.236` 第一阶段失败，而数据库初始化到 `37.241` 才完成，正式 TCP 服务 `37.358` 才 ready。健康日志在 `36.015` 已记录 `/run/postgresql:5432 - accepting connections`、退出 0，比正式 TCP 就绪早约 1.34 秒。原健康命令没有指定主机，提前探到了只监听 Unix socket 的初始化临时服务，导致迁移器抢先执行。已将正式 Compose PostgreSQL 健康命令改为 `pg_isready -h 127.0.0.1`，要求最终 TCP 服务就绪后才释放迁移依赖；没有给迁移器加等待、吞错或绕过正式身份。现有六项套件的真实新库启动就是回归，修复后候选 `5175443` 的全套独立复验已通过。

执行代理首轮真实运行已结束：6 项通过，退出码 0，1173.479 秒（包含初次下载与构建），镜像内自包含测试另为 62 项通过。自动发布目标标记 1、NATS in/out 增量 1/1；NATS 停止时目标待发布 1，恢复后标记与流量均满足；Core SIGTERM 退出 143，无 OOM，同卷重建保持迁移账本和业务行。唯一项目清理成功。此进程加载的是较早 runner，尚不含后补的环境隔离、诊断和 TCP 就绪修复，不能冒充最终候选验收。

主代理最终结果：Windows、Docker Engine 28.3.2、Compose 2.38.2-desktop.1、Python 3.10.9、websockets 16.0；镜像内 Java 21.0.11。故意给进程传入错误的宿主配置目录和 8443 端口，最终 runner 仍强制独立临时配置和随机端口，实际渲染检查通过。正式迁移/权限、HTTPS/WSS、自动发布、NATS 故障恢复、正常停止/保留卷重建、迁移故障阻止角色启动六项均通过。目标事件标记 1、NATS in/out 增量 1/1；停止 NATS 时待发布 1，恢复后标记与流量均满足；Core 退出 143、无 OOM。容器/卷/网络标签核对和清理成功，没有遗留测试容器。

Core/Gateway 同一生产镜像为 `sha256:6d87efe357623efb5cd9df52cf7f09e5a457de724544b252576d6e9892b4a8b3`。该真实 Dockerfile 构建的 62 项镜像内测试通过，后续独立运行复用构建缓存，不重复累计次数；完整 Java 回归未在本阶段重跑。测试 CA SHA-256 为 `e251683b05abb3810a6467cab02617b9057a7011ae1b4bf222eb77d3db16bfb3`，仅关联已清理的本次隔离项目，不作为后续部署的信任根。

## 探针阶段：负责人授权接手镜像工具

前阶段六项服务端集成通过后，负责人明确授权丙接手镜像内健康探针，并要求完成后在乙的合适 Issue 交接；最终由用户等待 CI 后自行合并，主代理和执行代理均不合并。本轮继续同一 #22 / PR #60，不接管 Java 装配或业务代码。

AI 建议采用独立 Java 标准库工具，放在 `health-probe/`，不加入应用 Maven 源目录。Dockerfile 在原有 Maven 层后复制、以 `javac --release 21` 编译，再将 class 打包进运行镜像，保留原应用测试/构建缓存。主代理复核后要求显式 `Proxy.NO_PROXY`，避免未来 JVM 代理配置将 loopback 请求转发；只接受合法端口，1 秒连接/7 秒读取期限，不跟重定向，仅 HTTP 200 返回成功，不输出正文或异常详情。

Compose 为两角色增加真实探针命令、5 秒间隔、12 秒进程上限、连续 3 次失败和 30 秒启动宽限。验证范围是角色 HTTP 进程与数据库连接，不扩大为 NATS、业务或消息/同步健康。保留原六场景，新增真实 PostgreSQL 停止时两角色 probe 非零和 Docker unhealthy、恢复后 healthy 与真实认证 HTTPS；再用真实 Gateway 改到 8081 验证端口继承，finally 恢复 8080 并等待 Caddy 路由恢复。套件预期从 6 项增为 8 项；本阶段新候选实际 8 项结果尚为 NOT_RUN，由主代理冻结后从干净快照独立运行。旧六项通过和旧镜像 62 项不能冒充新候选结果。

负责人按总文档复核职责边界后纠正：#22 负责独立服务端部署、验收和向甲交付真实 CA 指纹/信任步骤；甲的 Rust、WebView2 和安装版实际执行归桌面与最终联调，不作为 #22 结单门槛。消息/同步联合验证继续在对应任务跟踪。保留这些客户端场景 NOT_RUN，不将其误标为 #22 BLOCKED。

## 交付与边界

探针协议复核：主代理使用本机真实 HTTP 服务器和 `javac --release 21` 编译的独立探针检查 HTTP 200、503、跳转到成功页面的 302、延迟响应。最初强制 JVM 使用不可用代理时，正常接口被误判为失败；显式 `Proxy.NO_PROXY` 后四项全部通过、退出 0，每项确认服务端确实收到一次请求。延迟响应在 7.11 秒读取超时后返回非零；302 没有被跟随。该四项仅为工具 HTTP 协议验证，不替代八项生产容器验收，不与旧六项或镜像内测试累计。

本轮分支 `feat/pw-02-data-deploy-integration`，[Draft PR #60](https://github.com/MilkyChocolate/PlugWorldIM/pull/60) 关联 #22/#17。主代理首笔提交后 fetch/rebase 到甲 PR #59 合入的 main `84f2b84`，无冲突。初始公开候选 `12cf356`，诊断修复 `1669a6d`，TCP 就绪修复与独立验收候选 `5175443`；随后仅补本页与索引的实际结果。测试结束后 fetch 确认 main 未前进。基础检查 241 路径通过，首轮公开记录候选的 Bootstrap CI 成功；后续提交 CI 在 PR 单独核对。当前未合并，不关闭全部 #22。

本阶段已实现镜像内可执行探针与两角色 Compose healthcheck 候选，最终八项容器验收尚待主代理实测。Windows 安装版 Rust/WebView2 信任验收 NOT_RUN，归桌面/最终联调，已交接操作材料后不作为 #22 关闭前置；消息/同步与 ACK 场景继续在对应任务追踪。文档只提供当前部署公开根证书指纹核对和重建后复核步骤，不安装系统信任，不上传证书或私钥。GPT 辅助自查不是其他成员独立批准，最终取舍与合并责任仍由负责人承担；本 PR 最终由用户等待 CI 后自行合并。

回退使用后续 PR 撤销代码和 Compose 配置；本阶段没有新增 DDL，不回退或删除业务数据库。English presentation point: Verify revocations with database commit markers and NATS traffic, and prevent migration startup races by probing PostgreSQL TCP readiness.
