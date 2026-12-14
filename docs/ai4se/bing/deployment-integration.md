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
- 真实六服务验收：运行中，结果尚未产生；最终交付前应以实际输出更新。本套件预期为 6 个集成测试，内部复用业务检查，不能将两者相加。

## 交付与边界

本轮分支 `feat/pw-02-data-deploy-integration`。主代理先形成首笔提交，再 fetch/rebase：甲的 PR #59 已进入 main `84f2b84`，只涉及桌面、SDK 与共享文档，本轮同步无冲突，候选为 `12cf3562ff68192eef5525ecd5e8380c633fb38c`。这只记录当前候选，不预先声称提交已公开；PR 链接及后续验证结果由主代理补充。当前不声称已合并或完成全部 #22。

Java 镜像内可执行健康探针和两角色 Compose healthcheck 尚未交付，BLOCKED；Windows 安装版 Rust/WebView2 信任验收 NOT_RUN；消息/同步与 ACK 场景不属于本轮六项验收结果。文档只提供当前部署公开根证书指纹核对和重建后复核步骤，不安装系统信任，不上传证书或私钥。GPT 辅助自查不是其他成员独立批准，最终取舍与合并责任仍由负责人承担。
