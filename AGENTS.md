# PlugWorldIM 工作约定

## 启动顺序与本轮边界

先检查 Git 根目录、origin、分支、工作区差异与远端状态；阅读本文件、[任务表](docs/tasks.md)、[范围](docs/scope.md)、[协作记录](docs/teamwork.md)。一次只推进一个已认领任务，写入范围在任务与 PR 中明确；保留他人未提交文件、提交与 Issues，不自动暂存他人内容。

当前仅执行 PW-00 和 PW-01 的盘点准备。首次远端推送、创建 Issue、修改保护规则须先展示实际检查结果及具体操作，等待负责人明确授权。禁止强推 main 或共享分支、改写已合并历史、代署名或提前创建 course-base/course-v1.0；个人功能分支的 rebase 边界见下文。

负责人已确认本人为丙（MilkyChocolate），因创建仓库而额外承担本轮 PW-00 初始化；本次执行责任为丙，评审仍为乙。仓库创建者不等于甲，不据此转移桌面、SDK、CI 的后续日常维护职责。除 PW-00 的这项明确调整外，既定甲乙丙丁分工不变。

## 本地迁移入口

```text
PWIM_INPUT_DIR=./PlugWorldIM-MIGRATION-SUPPLEMENT.md
```

此处变量指向仓库根目录下被忽略的本地只读 Markdown 文件，**不是源码目录**。Git 不会自动设置该环境变量。执行获授权的代码迁移任务时，以项目根目录解析该入口，从文件读取源码仓库地址及固定版本，按既定方案逐文件选择、复用和改造；不得猜测地址或在个人目录搜索源码。本轮仅配置入口，未取得可公开迁移的源码与许可结论。

来源文件仅在本地使用，禁止提交。其仓库地址、提交号及历史关联不得写入受 Git 跟踪文件、提交信息、Issue、PR 或公开日志/AI4SE 证据。保留必要的版权与许可声明；若披露义务与保密边界冲突，先阻塞相关材料的导入。只记录本项目文件与本项目提交的验证证据。产品构建、测试、部署和 CI 必须脱离来源文件独立运行。

先用 git check-ignore 和 git ls-files 核验该入口被忽略且未被跟踪，再读取。不得整库盲拷、导入历史、密钥、真实证书/数据库、缓存或无关模块。盘点结论与最小输入见 [盘点准备](docs/inventory.md)。

## 目录责任与共享入口

| 职责 | 独占维护入口（对应材料到位后建立） | 评审人 |
| --- | --- | --- |
| 甲 | clients/desktop、clients/shared/protocol-sdk、CI、协作文档 | 乙 |
| 乙 | backend/java 的 pom.xml、Main、Config、Gateway、CoreAuth、Java Dockerfile、鉴权 Mapper/XML | 丙 |
| 丙 | Social、Groups、对应 Mapper/XML、迁移、Compose、Caddy、HTTP 文档 | 丁 |
| 丁 | Messages、Sync、SyncInput、SessionOutbox、对应 Mapper/XML、WSS 文档 | 甲 |

共享文件同一时间只有一名编辑者。跨边界改动先与负责人对齐；不以初始化名义代替乙、丙、丁实现业务。账号未确认不指派真实用户。

## 分支、rebase 与 PR

每项工作从最新 origin/main 创建自己的短期功能分支，所有代码和文档修改均在功能分支提交。main 用作集成分支，禁止直接推送、强推或删除，管理员日常操作同样遵守。保护规则的实际启用状态以 [主分支保护记录](docs/main-branch-protection.md) 和 GitHub 回读为准，不能把此约定当作远端已启用。

提交 PR 前先确保工作区干净，git fetch origin，然后在自己的功能分支执行 git rebase origin/main。处理冲突后重新检查最终差异并运行本任务相关测试，再推送功能分支、向 main 提交 PR。不得在 main 上执行这段 rebase，不得 rebase 他人或多人共用分支。若需中止冲突处理，使用 git rebase --abort。

已发布个人分支的 rebase 会改变提交 ID；仅在确认无人基于其开发、且该分支获准改写后，使用 git push --force-with-lease origin <个人功能分支>，禁止 --force。它不适用于 main 或共享分支；不得为通过检查覆盖他人新增提交。

PR 至少一名非作者批准，verify-bootstrap 及后续适用检查成功，所有评审讨论解决后才能合并。若 main 又前进，作者再次 fetch/rebase、复测并更新同一 PR；最终版本需重新获得批准。按既定方案用 GitHub 合并提交整合，rebase 是功能分支在 PR 前同步 main 的步骤。合入后复测 main，个人本地 main 仅快进更新（git pull --ff-only）。

## 契约、错误与验证

先确认输入输出、错误码、授权、幂等与事务边界，再实现。Core/MyBatis 与 Spring 事务共用数据源，Gateway 只读；成功 ACK 只能在提交后发出。参数绑定，错误显式传播；不得吞异常、静默成功或用伪数据替代真实结果。客户端每账号数据隔离，失败同步页不推进连续进度。

运行初始化脚本并检查暂存差异；产品改动增加与风险对应的真实测试。所有未执行项写 NOT_RUN，依赖不足写 BLOCKED。故障注入只在隔离环境。PR 提供命令、退出码、测试数、失败及复测、脱敏证据与回退方法。

本轮按主要初始化规范要求至少一名非作者评审、最终提交 CI 成功后用合并提交整合；已有乙 Issues 中的作者自查约定保留原样，团队需协调后统一，不能把作者自查记为独立批准。交接记录实际提交、Issue、PR、未提交文件、阻塞和下一步。课程报告与 20 分钟全员展示为英文，记录个人实际贡献与 AI 取舍。
