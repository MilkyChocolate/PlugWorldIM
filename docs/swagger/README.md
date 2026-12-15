# 本地 Swagger UI

按[部署说明](../../deploy/README.md)启动六服务并信任该部署的 Caddy 根证书，然后打开 `https://localhost:8443/docs/`。下拉框切换好友、群与成员快照两份 OpenAPI。页面、脚本、样式、契约均由同一 Caddy 提供，运行时不需要 CDN、npm、Node 或外部校验服务。

使用官方 npm swagger-ui-dist 5.36.0，精确包地址及 SHA-512 见 [vendor-lock.json](vendor-lock.json)。选取的浏览器资源未经修改，Apache-2.0 LICENSE、NOTICE 和 bundle 的第三方许可声明一并保留在 `public/vendor/`。

重建资源：`python docs/swagger/prepare.py`。脚本先核验完整归档的 SHA-512，再按固定文件名提取，不执行包脚本，不解压任意路径。`--archive <tgz>` 可指定预先下载的同一归档；摘要不匹配即失败。仓库直接提供必要资源，正常部署无需重新下载。

Authorize 中输入自己的 access token，不带 `Bearer ` 前缀。授权只保留在页面内存，切换文档后重新授权。Try it out 仅可请求当前部署同源接口，会执行真实写操作。群操作超时保留原始 requestId 和目标集合重试，不能用错误响应中的新跟踪 ID 创建另一次操作。用法和演示见 [HTTP 文档](../http.md)。

鉴权和增量同步的正式 OpenAPI 尚未由相应负责人交付，本页面只展示本任务实际维护的两份契约。现有同步入口的存在不等于成功分页已经实现。
