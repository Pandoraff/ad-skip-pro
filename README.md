# 净跃 AdSkip Pro

[![Android Build & Test](https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-1565C0?logo=android)](./app)
[![MinSDK](https://img.shields.io/badge/MinSDK-26%20(Android%208.0)-brightgreen)](./app/build.gradle.kts)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)

**净跃 AdSkip Pro** 是一款**免 Root、纯原生 Kotlin + Jetpack Compose** 开发的工程化 Android 全场景广告跳过工具。

它在单次无障碍树快照（Single-Pass `UiSnapshot`）架构下，将 **三态黑白名单 O(1) 路由**、**可自由组合的模块化规则引擎（M1~M6）**、**7 天跳过历史与 3 档误识别本地即时放行**、**国产 ROM 无障碍防杀自愈** 以及 **零配置无感脱敏上报闭环** 整合为一个轻量安装包（~10 MB）。

---

## 核心特性

### 1. 三态黑白名单与 O(1) 路由隔离
解决多级规则叠加拖慢无障碍响应速度的问题：
* **免检白名单（`BYPASS`）**：内置系统保护列表（桌面、最近任务、OriginOS 上滑控制中心、系统设置、权限弹窗、主流输入法）+ 用户自选免检 App（默认预置微信、支付宝），入口 **0ms 直接放行**。
* **专项黑名单（`DEDICATED`）**：为特定 App 手动组合专属规则模块或一键套用预设模板，**完全隔离无关通用扫描**。开箱已默认将 **红果免费短剧（`com.phoenix.read`）** 与 **红果免费漫剧（`com.kylin.read`）** 设为专项模式。
* **其余 App 通用默认（`DEFAULT_GENERIC`）**：除上述两类外的所有 App 统一走轻量级节点规则（M1~M4），**绝不触发耗时的视觉截图模块**。

### 2. 六大可组合规则模块（M1 ~ M6）
所有节点模块共享同一份内存不可变快照，按开销分级短路执行（`<2ms` → `<5ms` → 限流视觉）：

| 模块 ID | 名称 | 开销分级 | 核心能力 |
| :--- | :--- | :---: | :--- |
| `M1_GENERIC_SKIP` | 通用开屏跳过 | 极速节点 | 显式跳过/关闭词 + 自定义关键词 + `handsOff` / `dangerous` / `notAdSkip` 三层安全护栏 |
| `M2_SDK_ALLIANCE` | 广告联盟 SDK 精准匹配 | 极速节点 | 穿山甲 (`tt_*`)、快手 (`ksad_*`)、倍孜 (`beizi_*`)、Sigmob (`sig_*`)、`xadsdk_*` 跳过/关闭 ID |
| `M3_TWIST_POPUP` | 摇一摇 / 扭一扭广告 | 上下文启发 | 识别大面积摇一摇/扭一扭容器并自动点击右上角关闭热区 |
| `M4_CONTEXT_CLOSE` | 广告上下文角落关闭 | 上下文启发 | `adContext` 严格门控下的无文字关闭图标、角落 `×/关闭` 与右上角自绘关闭按钮 |
| `M5_BYTEDANCE_DRAMA` | 字节短剧 / 漫剧专属引擎 | 上下文启发 | 平等支持红果短剧与漫剧：倒计时优先跳、显式上滑、正剧播放保护、直播/TextureView/商城卡片/角标、补扫链、断网保护、800ms 稀疏树确认 |
| `M6_VISION_FALLBACK` | 无文字自绘广告视觉兜底 | 视觉截图 | 内存像素统计（不落盘、不做 OCR）：横屏竖屏素材（Pillarbox）、实心橙色 CTA 按钮、底部纯黑「上滑继续」提示栏，双帧不同截图确认 |

### 3. 7 天跳过历史 + 误识别本地放行补正 + 失败实效回检
* **全量记录留存 7 天**：SQLite 自动留存最近 7 天所有命中记录（含 **已执行**、**操作直接失败 `ACTION_FAILED`**、以及 **动作发出后仍在同一广告页重试的未生效 `INEFFECTIVE`**），自动清理超期数据。
* **3 档精度本地一键放行**：在历史页点击任意误识别条目，可选择：
  1. **仅放行此精确控件指纹（默认推荐）**：自动归一化倒计时数字与 5% 屏幕网格坐标，精准放行误判控件，不影响同 App 其它广告；
  2. **在该 App 禁用此子规则**；
  3. **将该 App 加入免检白名单**。
* 所有放行记录可在「误判豁免」页随时一键撤销。

### 4. 无感脱敏上报体系（Cloudflare Workers + D1 / GitHub Issues）
* **三类完整问题闭环**：
  * `false-positive`（误识别）：历史页标记放行时可选顺带上报；
  * `action-failed`（识别到但操作未成功/未生效）：历史页一键上报，或开启「失败自动无感诊断」（同类每日限 1 次，断网自动入离线队列联网补发）；
  * `missed-ad`（漏识别广告）：长按悬浮球或点击通知栏「反馈当前广告没跳过」，瞬时抓取脱敏界面结构。
* **用户零感知免配置**：编译期通过 `BuildConfig` 注入网关地址，最终用户安装 APK 后无需填写任何 URL；Token 仅保存在 Cloudflare Worker Secret 中，绝不暴露于客户端或仓库。
* **端侧强制脱敏**：自动跳过所有 `EditText` 输入框内容、替换手机号/身份证/邮箱正则、裁剪 >28 字长文本。

### 5. 国产 ROM 免 Root 防杀自愈
* 通过一次 `adb shell pm grant com.adskip.pro android.permission.WRITE_SECURE_SETTINGS` 授权即可激活防杀自愈，系统清理后台或关闭无障碍时自动恢复，并配合 60 秒低频守卫兼顾省电与稳定。

---

## 工程结构

```text
ad-skip-pro/
├── app/src/main/java/com/adskip/pro/
│   ├── core/          # 纯 Kotlin 核心层（零 Android 依赖，100% JVM 单测覆盖）
│   │   ├── model/     # UiSnapshot, NodeSignature, AppPolicy, SuppressionRule
│   │   ├── policy/    # AppPolicyRouter, SystemProtection, SuppressionMatcher
│   │   ├── rules/     # RuleModule 接口 + M1~M6 独立模块 + SafetyGuards
│   │   ├── vision/    # Pillarbox, OrangeButton, BottomHintBar 像素算法
│   │   └── detect/    # DetectionEngine, TimePolicy, ScreenshotCriteria
│   ├── data/          # SQLite v2 (7天历史/黑白名单/豁免表/离线队列) + AppRepository
│   ├── service/       # AdSkipAccessibilityService, SinglePassSnapshotBuilder, ActionExecutor, FloatingBallService, KeepAliveManager
│   ├── report/        # Desensitizer 端侧脱敏器, GitHubReportUploader
│   └── ui/            # Jetpack Compose Material3 (首页 / 名单规则 / 历史补正 / 设置)
├── app/src/test/      # JVM 单元测试（核心路由、规则、防误触、豁免、视觉、脱敏）
├── report-gateway/    # Cloudflare Workers + D1 免费去重聚合上报网关 & Web 看板
└── .github/workflows/ # GitHub Actions 自动单测与 Release APK 构建
```

---

## 本地构建与测试

环境要求：JDK 17+、Android SDK（compileSdk 36）。

```bash
# 运行全部纯 Kotlin 核心单元测试
./gradlew testDebugUnitTest

# 构建 Release 安装包（如需内置无感上报网关，先在 local.properties 配置 report.gateway.url 与 report.gateway.key）
./gradlew assembleRelease
```

### 部署免配置上报网关
详见 [report-gateway/README.md](./report-gateway/README.md)。部署一次 Cloudflare Worker 后，将地址写入 `local.properties`（或 GitHub Actions Secrets `ADSKIP_REPORT_URL` / `ADSKIP_REPORT_KEY`）重新打包即可实现全自动零配置上报。

---

## 致谢与免责声明
* 短剧视觉兜底与补扫链设计参考并致敬了开源社区项目 [clarithromycine/ad-auto](https://github.com/clarithromycine/ad-auto) 与 [lifeiyu-44/hongguo-ad-skipper](https://github.com/lifeiyu-44/hongguo-ad-skipper)。
* 本项目仅供个人学习、无障碍辅助研究与自用测试，不修改任何第三方 App 安装包、不绕过会员付费内容。使用前请自行评估并遵守相关应用的用户协议。
