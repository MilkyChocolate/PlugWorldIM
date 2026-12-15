# 本地 Swagger UI

按[部署说明](../../deploy/README.md)启动六服务并信任该部署的 Caddy 根证书，然后打开 `https://localhost:8443/docs/`。下拉框切换鉴权、好友、群与成员快照、增量同步四份 OpenAPI，默认显示鉴权。页面、脚本、样式、契约均由同一 Caddy 提供，运行时不需要 CDN、npm、Node 或外部校验服务。

使用官方 npm swagger-ui-dist 5.36.0，精确包地址及 SHA-512 见 [vendor-lock.json](vendor-lock.json)。选取的浏览器资源未经修改，Apache-2.0 LICENSE、NOTICE 和 bundle 的第三方许可声明一并保留在 `public/vendor/`。

重建资源：`python docs/swagger/prepare.py`。脚本先核验完整归档的 SHA-512，再按固定文件名提取，不执行包脚本，不解压任意路径。`--archive <tgz>` 可指定预先下载的同一归档；摘要不匹配即失败。仓库直接提供必要资源，正常部署无需重新下载。

Authorize 中输入自己的 access token，不带 `Bearer ` 前缀。授权只保留在页面内存，切换文档后重新授权。Try it out 仅可请求当前部署同源接口，会执行真实写操作。群操作超时保留原始 requestId 和目标集合重试，不能用错误响应中的新跟踪 ID 创建另一次操作。用法和演示见 [HTTP 文档](../http.md)。

[鉴权契约](../../contracts/http/auth.openapi.json)按当前 CoreAuth/AuthService 整理，覆盖注册、登录、原生刷新、退出、个人资料和精确用户搜索；乙已在 PR #80 确认字段/错误边界静态复核通过。登录后 access token 在 tokens，用户 ID 在 session；登录响应没有 user。注册/登录/刷新无需 Authorize；资料、搜索和退出需要有效 Bearer。刷新凭据只供临时测试输入，不得将真实凭据保存到示例、页面持久存储、日志或共享截图。Try it out 会轮换刷新令牌、替换或撤销真实会话，测试账号应独立。

[同步契约](../../contracts/http/sync.openapi.json) 已随 #85 合入主线。切换 Sync 后重新 Authorize；用户增量页以字符串 "0" 开始，后续使用真实响应中的 nextCursor；会话历史填写当前有权访问的 conversationId，以 afterSeq=0 或已有连续序号开始。两项操作均为 POST，syncVersion 固定 "1.0"，limit 为正整数（服务端最多返回 100 条）。示例游标仅用于说明结构；实际续页必须使用服务端签发的当前账号游标。完整历史权限与错误处理见 [同步约定](../sync.md) 和 [HTTP 文档](../http.md)。
