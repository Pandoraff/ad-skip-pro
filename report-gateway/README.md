# AdSkip Pro GitHub Issues 免费上报网关

基于 **Cloudflare Workers 免费套餐（10万次/天）** 将客户端上报的脱敏报告（`false-positive` 误识别 / `action-failed` 识别到但操作未成功 / `missed-ad` 漏识别）自动转为 **GitHub Issues**，并按 `(kind, packageName, ruleId)` 自动归并评论防刷屏。

## 让用户完全无感知（编译期内置免配置）

1. 在 GitHub 创建一个用于收集反馈的仓库（可以是 **Private 私有仓库**，如 `ad-skip-pro-reports`）。
2. 在 GitHub 生成一个 Fine-grained Personal Access Token，仅勾选该仓库的 **Issues: Read and write** 权限。
3. 修改 `wrangler.toml` 中的 `GITHUB_OWNER` 与 `GITHUB_REPO`，在 `report-gateway/` 下部署一次：

```bash
npm install
npx wrangler login
npx wrangler secret put GITHUB_TOKEN      # 粘贴第 2 步的 GitHub Token
npx wrangler secret put REPORT_SECRET     # 可选：自定义上报口令，防陌生人刷屏
npx wrangler deploy
```

4. 把得到的 Worker 地址写进项目根目录的 `local.properties`（不会被 git 提交），或配置为 CI 环境变量 `ADSKIP_REPORT_URL` / `ADSKIP_REPORT_KEY`：

```properties
report.gateway.url=https://adskip-report-gateway.yourname.workers.dev/report
report.gateway.key=你的自定义口令
```

5. 重新执行 `.\gradlew.bat assembleRelease` 打包：
   - 网关地址会被编译期自动注入 `BuildConfig.DEFAULT_REPORT_GATEWAY_URL`；
   - **最终用户安装 APK 后无需填写任何链接或配置**：点一键上报、或遇到操作失败自动诊断时全程零感知直达你的 GitHub Issues，断网时自动进入本地队列联网补发！
