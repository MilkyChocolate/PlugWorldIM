# 乙：Java 实现与交接

负责人：Anran-code。工作关联：[#1 PW-03](https://github.com/MilkyChocolate/PlugWorldIM/issues/1) 及子任务 #3–#8。本批采用作者自查，未记为独立评审。

## 2026-12-15 同步、消息入口与 Java 验证

本轮对应 [#5](https://github.com/MilkyChocolate/PlugWorldIM/issues/5) 和 [#8](https://github.com/MilkyChocolate/PlugWorldIM/issues/8)，详细决策见[乙的五阶段记录](ai4se/yi/gateway-integration.md)。

| 交付 | 已验证 | 后续工作 |
| --- | --- | --- |
| [#57](https://github.com/MilkyChocolate/PlugWorldIM/pull/57) 与 [#58](https://github.com/MilkyChocolate/PlugWorldIM/pull/58) | 周期发布、恢复补发、停止顺序、登录与退出并发保护 | 协助丁验证同步读侧的稳定分页 |
| [#62](https://github.com/MilkyChocolate/PlugWorldIM/pull/62) | 两条同步入口校验请求和身份，按用户验签，数据库查询未提供时返回 503 | #14 注入 SyncHttp.Queries，验证实际成员权限、分页与失权语义 |
| [#63](https://github.com/MilkyChocolate/PlugWorldIM/pull/63) | WebSocket 身份绑定、转发、请求与回执关联、拒绝及不确定结果处理 | #13 合入后注册 MessageHttp.Sender，联验消息投递与 #15 重试 |
| [Java 验证命令](../backend/java/README.md) | 构建、真实数据库和 NATS 测试、打包运行、报告计数与制品摘要 | 甲确认 CI 工作流接入 |

在 `f469e1f` 使用真实桌面工作区代码和 SDK 连接临时 HTTPS/WSS 入口，三次绑定覆盖登录、刷新换连接和再次登录。登录替换触发旧工作区的 `auth.replaced` 状态。Tauri IPC 使用内存凭据和 SQLite 适配。Windows 安装版、实际 UI 渲染与该版本的同步查询均未验收。

消息事务草稿的隔离联测与主线测试分别记录。主线暂时没有生产消息发送服务、接收方消息推送和数据库增量查询。下方按当时版本保留部署结果。

## 2026-12-14 容器与 HTTPS/WSS 验收

乙在 `34e2866` 上验证 [#8](https://github.com/MilkyChocolate/PlugWorldIM/issues/8)。使用 WSL 2 Ubuntu 22.04、隔离网络、Docker Engine 29.10.2 和 Compose 5.8.1，按 [部署说明](../deploy/README.md) 生成独立配置。构建时通过临时代理访问依赖服务，Java 和迁移镜像分别用仓库 Dockerfile 构建，再用原 Compose 配置启动。未改动 Compose、Caddy、迁移脚本或系统证书信任库。

| 检查 | 实测结果 |
| --- | --- |
| Java 21.0.13.1 镜像 | Maven 60 项通过，失败、错误、跳过均 0。双角色同一镜像，以 UID/GID 10001 运行 |
| 制品 | 本次镜像 ID `sha256:99d6cf170258006a2a26be7635a0e0f7262fa16a1ddbbb5e10f6daf05dcf1f50`，两端 JAR SHA-256 均为 `c211e7ec3ed102a4259811ab3c158f60ee684fb7d5b30865a60b5205fa69b20f` |
| 迁移与服务 | PostgreSQL 16.16、NATS 2.10.29 和 Caddy 2.11.9 健康。三步迁移退出 0，账本 2 行。Core、Gateway 通过各自内部健康检查，数据库均为 UP。仅 Caddy 发布回环 HTTPS 端口 |
| [验收脚本](../backend/java/verify-deployment.py) | 按 [Java 说明](../backend/java/README.md) 使用 Python 3.10 和 websockets 15.0.1，六组检查通过。验证未绑定及无效凭据拒绝、刷新重放、好友与群回执、分页、WSS 心跳及撤销关闭。未确认隔离及关闭断言时均退出 2，错误信任链退出 1 |
| 重建及故障复测 | Compose down 保留卷，再 up 后迁移记录、用户、会话和待发布数保持 2、6、6、4，六组复测通过。仅在该隔离环境停用 NATS 后六组仍通过，恢复后观察到两个 NATS 客户端连接 |

首轮临时探针把 Caddy 的纯文本 404 当 JSON 解析，已改为只解析业务响应并复测。撤销检查保留数据库轮询，仍有待发布记录。周期自动发布、消息收发与 Windows 桌面联调 NOT_RUN。验收脚本会写测试数据，停止容器或回退代码不会清空数据库。

## 首批实现范围（历史记录）

已建立 Java 21、Spring Boot 3.5.16、MyBatis 3.0.5 工程及 Core/Gateway 双角色。认证实现、SQL、测试和本记录属于乙；未修改其他成员的业务模块、迁移、部署或 CI。

| 工作项 | 当前实现 | 剩余工作 / 责任人 |
| --- | --- | --- |
| 构建与配置 | 可执行双角色 JAR；显式配置与凭据文件；配置错误拒绝启动 | 乙、丙：部署配置联调 |
| MyBatis | 角色内扫描；参数绑定；UUID、时间和 JSONB 真实往返测试 | 乙、丙：对接正式迁移 |
| 事务 | Core 共用 DataSource；用户行串行登录；凭据行串行刷新；事件失败回滚 | 乙、丁：生产撤销适配器 |
| CoreAuth | 注册、登录、本人资料、精确用户名搜索；刷新轮换与重放拒绝 | 甲、乙：桌面端联调 |
| 会话生命周期 | 单 DESKTOP 槽、epoch 校验、替换和退出事务逻辑 | 丁提供生产 Outbox 后完成验收 |
| Gateway | 六个认证/用户 HTTP 路由；WebSocket 绑定、心跳、会话复核与数据库轮询撤销 | 乙：NATS、消息路由；丙：Caddy TLS |
| 数据权限 | 隔离 PostgreSQL 只读角色不能读凭据、写入或建表 | 丙：落实正式角色迁移 |
| 好友、群、消息与同步 | 预留各模块边界；当前不返回消息成功 ACK | 丙、丁提供业务组件后由乙接线 |

## 接口衔接

HTTP 登录协议版本为 `1`，WebSocket 信封版本为 `1.0`，客户端为 `DESKTOP`。Gateway 拒绝 WebSocket URL 查询参数，令牌通过 `auth.bind` 传递。数据库复核覆盖签名、过期时间、槽状态、sessionId 和 epoch。

`RevocationWriter.enqueue(eventId,userId,sessionId,reason)` 是乙侧适配端口，须接入丁的生产 Outbox，在当前事务内写入撤销记录及待发布事件。缺少适配 Bean 或写入失败时，替换登录与退出明确失败并回滚。测试适配器仅用于验证事务边界，不能算作生产 Outbox 实现。

`UserMapper` 管理用户建立与查询，`SessionMapper` 管理会话锁和写入，`GatewaySessionMapper` 只读取会话槽与撤销原因。最终表结构、约束及权限以丙交付的迁移为准；当前集成测试使用隔离的最小 Schema。

## 验证记录

本机显式使用 JDK 21.0.13.1、Maven 3.9.15。运行命令为 `mvn -B -f backend/java/pom.xml clean verify`，报告位于 `backend/java/target/surefire-reports/`。

| 检查 | 状态 | 结果 |
| --- | --- | --- |
| Java clean verify | PASS | 47 项，失败 0、错误 0、跳过 0；退出 0 |
| 最新 main 上的干净检出复跑 | PASS | 导出已提交文件，重新 clean verify；47 项全部通过，退出 0 |
| JAR 资源及字节码 | PASS | 3 个 Mapper XML、26 个应用类；全部 class major 65（Java 21） |
| 初始化检查 | PASS | 必要文件、任务、验收及链接检查；15 项隔离检查通过 |
| 配置、角色、健康与令牌测试 | PASS | 31 项 |
| PostgreSQL 16.16 集成 | PASS | 16 项；实际 Mapper、UUID/时间/JSONB、权限、轮换、并发与故障回滚 |
| 实际 HTTP/WebSocket | PASS | 集成测试启动两个角色，验证代理、绑定、心跳及撤销关闭；明文本机端口 |
| 缺失撤销适配器 | PASS | 明确失败，事务回滚，保留原会话 |
| 数据库故障 | PASS | 隔离注入查询故障，实际 HTTP 返回 500，不回显凭据 |
| 基础阶段独立构建与 JAR 启动 | PASS | 基础提交 28 项；干净副本构建、双角色启动及缺失 XML 失败检查通过 |
| 正式迁移、生产 Outbox 与 NATS | BLOCKED | 等待 PW-02、PW-06 最小交付 |
| Caddy HTTPS/WSS 联调 | BLOCKED | 等待部署配置 |
| Docker 镜像构建与运行 | NOT_RUN | 本机未提供 Docker |

测试会自动启动并关闭临时 PostgreSQL，首次运行下载声明的测试依赖。测试 Schema 和事件适配器仅存在于测试代码中。Docker 构建阶段使用普通用户，以满足 PostgreSQL 初始化要求；镜像仍需实测。

## 自查与回退

2026-12-14：接入丙交付的好友 HTTP 服务。默认 Core 注册 Social/SocialHttp，Gateway 转发 `/v1/friends` 和 `/v1/friends/{friendUserId}`；不改动丙的业务逻辑。真实 PostgreSQL、正式 DDL 和默认双角色 HTTP 测试验证加好友首次 201、重试 200、列表可见以及一条好友关系和四条用户事件；专项 6 项测试通过。首次完整测试因本机缺少 PostgreSQL 16 `psql` 客户端，两个角色专项测试未进入业务断言；准备并校验 PostgreSQL 16.16 客户端后复测 `clean verify`，118 项全部通过，失败/错误/跳过均 0，退出 0。丙的群、消息和增量同步仍按各自任务接线。

2026-12-13 补充：按甲已确认的鉴权协议，刷新成功后使用新连接绑定新令牌，不在原连接重复绑定。修复访问令牌到期被误发为会话撤销的问题；轮询发现到期时仅关闭旧连接，保留刷新能力。新增实际 WebSocket 到期及刷新测试，JDK 21 clean verify 退出 0，48 项全部通过（17 项 PostgreSQL 集成）。已在 main e72bf19 上完成 rebase，48 项复测通过；丁的独立组件脚本 174 项检查及初始化 15 项隔离检查也通过。使用新的集成分支保留旧候选基点；此前 47 项干净检出结果仍属于前一版本。

作者自查覆盖 SQL 绑定、锁顺序、成功响应时机、凭据存储、错误传播及模块边界。密码完整预散列后交由 BCrypt，刷新凭据只存哈希；令牌签名采用常量时间比较。消息模块尚未接入时，不发送成功 ACK。

本批未执行生产数据库变更。合入后如需回退，使用新的回退提交保留历史。各 Issue 在完整验收通过前保持打开，当前测试结果不代表六服务联合验收完成。

## 2026-12-13：生产 Outbox 入口接线

基于 main d1f9442，Core 显式导入丁交付的 OutboxConfiguration；Gateway 不加载撤销写入器和发布事务适配器。默认入口下退出与替换登录已通过正式 DDL、真实 PostgreSQL 和 HTTP 验证，两个事件写入点失败均回滚会话与事件；覆盖 Core/Gateway Bean 隔离。原鉴权故障注入测试显式选择测试适配器，生产接线由 CoreOutboxWiringTest 独立验证。

JDK 21.0.13.1、Maven 3.9.15，clean verify 退出 0，66 项测试通过，失败/错误/跳过均 0。初始化检查与 15 项隔离检查通过。验证基于按 Git 对象哈希核验的完整提交文件副本，未依赖其他工作区。

NATS 连接、周期发布及 Gateway 消费尚未接线；本批不启动后台线程、不标记事件已投递。正式迁移执行器、生产权限、Docker/TLS 与完整部署仍需联调。本批修改限乙的 Core 装配、测试和说明，未改变丁的实现及丙的迁移。回退使用新增回退提交，不删除待发布事件。
