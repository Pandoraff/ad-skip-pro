package com.adskip.pro.core

import com.adskip.pro.core.detect.DetectionEngine
import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.AppPolicy
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.core.model.BoundsRect
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.SnapshotNode
import com.adskip.pro.core.model.SuppressionRule
import com.adskip.pro.core.model.UiSnapshot
import com.adskip.pro.core.policy.AppPolicyRouter
import com.adskip.pro.core.policy.RulePresets
import com.adskip.pro.core.policy.SuppressionMatcher
import com.adskip.pro.core.rules.M1GenericSkipModule
import com.adskip.pro.core.rules.M2SdkAllianceModule
import com.adskip.pro.core.rules.M3TwistPopupModule
import com.adskip.pro.core.rules.M4ContextCloseModule
import com.adskip.pro.core.rules.M5BytedanceDramaModule
import com.adskip.pro.core.rules.ModuleIds
import com.adskip.pro.core.rules.RuleRegistry
import com.adskip.pro.core.rules.SafetyGuards
import com.adskip.pro.report.Desensitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {

    private fun createEngine(policies: List<AppPolicy> = RulePresets.defaultSeedPolicies(1_000L)): DetectionEngine {
        val router = AppPolicyRouter(RuleRegistry.createAllModules(), selfPackageName = "com.adskip.pro")
        router.updatePolicies(policies)
        return DetectionEngine(router = router, suppressionMatcher = SuppressionMatcher())
    }

    private fun makeSnapshot(
        pkg: String,
        nodes: List<SnapshotNode>,
        screenW: Int = 1260,
        screenH: Int = 2800,
        hasVideoSurface: Boolean = false,
        hasTextureView: Boolean = false,
        hasScrollable: Boolean = false,
    ): UiSnapshot {
        val pageText = nodes.filter { it.isVisibleToUser }.joinToString(" ") { it.combinedLabel }.trim()
        val compact = pageText.replace(Regex("\\s+"), "")
        val hasCd = SafetyGuards.hasCountdown(pageText, compact)
        return UiSnapshot(
            packageName = pkg,
            activityName = "TestActivity",
            screenWidth = screenW,
            screenHeight = screenH,
            density = 3f,
            timestampMs = 10_000L,
            nodes = nodes,
            totalVisitedNodes = nodes.size,
            hasVideoSurface = hasVideoSurface,
            hasTextureView = hasTextureView,
            hasScrollableContent = hasScrollable,
            hasWebView = false,
            pageText = pageText,
            compactPageText = compact,
            adContext = SafetyGuards.hasAdContext(pageText, compact, nodes),
            hasCountdown = hasCd,
            remainingCountdownSec = if (hasCd) SafetyGuards.remainingCountdownSeconds(pageText, compact) else null,
            hasSwipeLock = SafetyGuards.hasSwipeLock(pageText, compact),
            hasUpcomingAd = SafetyGuards.hasUpcomingAd(pageText, compact),
            hasPlaybackControls = SafetyGuards.hasPlaybackControls(pageText, compact),
        )
    }

    private fun node(
        idx: Int = 0,
        pkg: String = "com.example.app",
        cls: String = "android.widget.TextView",
        id: String = "",
        text: String = "",
        desc: String = "",
        bounds: BoundsRect = BoundsRect(950, 120, 1180, 200),
        clickable: Boolean = true,
        editable: Boolean = false,
    ) = SnapshotNode(
        index = idx,
        parentIndex = -1,
        packageName = pkg,
        className = cls,
        fullViewId = if (id.isEmpty()) "" else "$pkg:id/$id",
        viewId = id,
        text = text,
        contentDesc = desc,
        bounds = bounds,
        isClickable = clickable,
        isVisibleToUser = true,
        isScrollable = false,
        isEditable = editable,
    )

    @Test
    fun bypassWhitelistAndSystemProtectionSkipImmediately() {
        val engine = createEngine()
        // 微信默认在免检白名单
        val wxSnap = makeSnapshot("com.tencent.mm", listOf(node(pkg = "com.tencent.mm", text = "跳过广告")))
        val wxRes = engine.evaluate(wxSnap, now = 10_000L)
        assertEquals(AppPolicyMode.BYPASS, wxRes.routeMode)
        assertNull(wxRes.decision)

        // vivo OriginOS 桌面内置系统保护
        val sysSnap = makeSnapshot("com.bbk.launcher2", listOf(node(pkg = "com.bbk.launcher2", text = "跳过广告")))
        val sysRes = engine.evaluate(sysSnap, now = 10_000L)
        assertEquals(AppPolicyMode.BYPASS, sysRes.routeMode)
        assertNull(sysRes.decision)
    }

    @Test
    fun dedicatedRouteSupportsBothHongguoDramaAndManjuEqually() {
        val engine = createEngine()

        // 红果免费漫剧 com.kylin.read 路由应自动命中专属模式并挂载 M5 + M6
        val route = engine.router.resolve("com.kylin.read")
        assertEquals(AppPolicyMode.DEDICATED, route.mode)
        assertTrue(route.visionEnabled)
        assertTrue(route.modules.any { it.moduleId == ModuleIds.BYTEDANCE_DRAMA })

        // 漫剧插播「上滑继续看漫剧」-> 自动上滑
        val manjuAd = makeSnapshot(
            pkg = "com.kylin.read",
            nodes = listOf(node(pkg = "com.kylin.read", text = "上滑继续看漫剧")),
        )
        val out = engine.evaluate(manjuAd, now = 10_000L)
        assertNotNull(out.decision)
        assertEquals(ActionKind.SWIPE_UP, out.decision?.actionKind)
        assertEquals(M5BytedanceDramaModule.RULE_SWIPE_HINT, out.decision?.ruleId)

        // 漫剧正剧播放保护（含倍速/选集/第12集）-> 绝不误划
        val playback = makeSnapshot(
            pkg = "com.kylin.read",
            nodes = listOf(
                node(0, pkg = "com.kylin.read", text = "第12集"),
                node(1, pkg = "com.kylin.read", text = "倍速"),
                node(2, pkg = "com.kylin.read", text = "立即领取"),
            ),
        )
        val playOut = engine.evaluate(playback, now = 20_000L)
        assertNull(playOut.decision)
    }

    @Test
    fun genericRouteSkipsHeavyVisionAndMatchesSplashAndSdkAndTwist() {
        val engine = createEngine()

        // 普通 App 不应开启 M6 视觉截图
        val route = engine.router.resolve("com.some.news")
        assertEquals(AppPolicyMode.DEFAULT_GENERIC, route.mode)
        assertFalse(route.visionEnabled)

        // M1 通用跳过，同时忽略「跳过片头」
        val notAd = makeSnapshot("com.some.news", listOf(node(pkg = "com.some.news", text = "跳过片头")))
        assertNull(engine.evaluate(notAd, now = 10_000L).decision)

        // M1 命中开屏「跳过 5s」
        val splash = makeSnapshot("com.some.news", listOf(node(pkg = "com.some.news", text = "跳过 5s")))
        val splashRes = engine.evaluate(splash, now = 10_000L)
        assertEquals(M1GenericSkipModule.RULE_SHORT_SKIP, splashRes.decision?.ruleId)

        // M2 命中快手 SDK 跳过 ID
        val sdkSnap = makeSnapshot("com.other.app", listOf(node(pkg = "com.other.app", id = "ksad_splash_skip_tv", text = "")))
        val sdkRes = engine.evaluate(sdkSnap, now = 20_000L)
        assertEquals(M2SdkAllianceModule.RULE_SDK_SKIP_CLOSE_ID, sdkRes.decision?.ruleId)

        // M3 命中摇一摇大容器 -> 右上角盲点
        val twistSnap = makeSnapshot(
            "com.twist.app",
            listOf(
                node(
                    pkg = "com.twist.app",
                    id = "beizi_twist_root",
                    text = "扭一扭跳转详情",
                    bounds = BoundsRect(100, 400, 1100, 1600),
                ),
            ),
        )
        val twistRes = engine.evaluate(twistSnap, now = 30_000L)
        assertEquals(M3TwistPopupModule.RULE_TWIST_TOP_RIGHT, twistRes.decision?.ruleId)
        assertEquals(ActionKind.TAP_COORDS, twistRes.decision?.actionKind)
    }

    @Test
    fun suppressionRuleInterceptsFalsePositivePreciselyWithoutAffectingOtherAds() {
        val engine = createEngine()

        // 模拟误点按钮：text="跳过 3s", id="custom_btn", bounds=[950,120][1180,200]
        val btn = node(pkg = "com.demo.app", id = "custom_btn", text = "跳过 3s", bounds = BoundsRect(950, 120, 1180, 200))
        val snap1 = makeSnapshot("com.demo.app", listOf(btn))
        val first = engine.evaluate(snap1, now = 10_000L)
        assertNotNull(first.decision)

        // 用户把这次记录标记为误识别 -> 生成精确指纹豁免（数字已归一化为 "跳过 #s"）
        val sig = first.decision!!.signature
        assertEquals("跳过 #s", sig.normalizedText)
        engine.suppressionMatcher.updateRules(
            listOf(
                SuppressionRule(
                    id = 42L,
                    packageName = sig.packageName,
                    moduleId = sig.moduleId,
                    ruleId = sig.ruleId,
                    viewId = sig.viewId,
                    normalizedText = sig.normalizedText,
                    quantizedBounds = sig.quantizedBounds,
                    note = "误点测试按钮",
                ),
            ),
        )

        // 即使倒计时数字变成 "跳过 2s"，依然被精确放行！
        val snap2 = makeSnapshot("com.demo.app", listOf(btn.copy(text = "跳过 2s")))
        val second = engine.evaluate(snap2, now = 20_000L)
        assertNull(second.decision)
        assertEquals(42L, second.suppressedByRuleId)

        // 但同一个 App 里的真正广告按钮（不同 viewId / 坐标）仍正常跳过！
        val realAdBtn = node(pkg = "com.demo.app", id = "tt_splash_skip", text = "跳过广告", bounds = BoundsRect(900, 80, 1100, 150))
        val snap3 = makeSnapshot("com.demo.app", listOf(realAdBtn))
        val third = engine.evaluate(snap3, now = 30_000L)
        assertNotNull(third.decision)
    }

    @Test
    fun contextCloseRequiresAdContextAndPreventsHandsOffAndDangerousClicks() {
        val engine = createEngine()

        // 无广告上下文时，普通右上角「关闭」绝不点击
        val normalClose = makeSnapshot("com.normal.app", listOf(node(pkg = "com.normal.app", text = "关闭")))
        assertNull(engine.evaluate(normalClose, now = 10_000L).decision)

        // 有广告上下文时，命中角落关闭，但绝不点「立即下载」
        val adWithClose = makeSnapshot(
            "com.normal.app",
            listOf(
                node(0, pkg = "com.normal.app", text = "广告", bounds = BoundsRect(40, 120, 140, 180)),
                node(1, pkg = "com.normal.app", text = "立即下载跳过", bounds = BoundsRect(200, 2000, 900, 2150)),
                node(2, pkg = "com.normal.app", text = "×", bounds = BoundsRect(1120, 120, 1200, 200)),
            ),
        )
        val res = engine.evaluate(adWithClose, now = 20_000L)
        assertEquals(M4ContextCloseModule.RULE_CORNER_CLOSE, res.decision?.ruleId)
        assertEquals(2, res.decision?.targetNodeIndex)
    }

    @Test
    fun desensitizerStripsSensitivePatternsAndLongTexts() {
        assertEquals("联系 <phone>", Desensitizer.sanitizeShortText("联系 13812345678"))
        assertEquals("邮箱 <email>", Desensitizer.sanitizeShortText("邮箱 test@example.com"))
        assertTrue(Desensitizer.sanitizeShortText("这是一段很长的聊天记录或隐私正文内容，不应该被原样上传到公网平台").startsWith("<text len="))

        val snap = makeSnapshot(
            "com.kylin.read",
            listOf(
                node(0, pkg = "com.kylin.read", cls = "android.widget.EditText", text = "mySecretPassword", editable = true),
                node(1, pkg = "com.kylin.read", text = "跳过 5s"),
            ),
        )
        val summary = Desensitizer.buildDesensitizedTreeSummary(snap)
        assertFalse(summary.contains("mySecretPassword"))
        assertTrue(summary.contains("<editable>"))
        assertTrue(summary.contains("跳过 5s"))
    }

    @Test
    fun actionFailedReportContainsFailureDetailAndDesensitizedFingerprint() {
        val sig = NodeSignature(
            packageName = "com.kylin.read",
            activityName = "ShortSeriesActivity",
            moduleId = ModuleIds.BYTEDANCE_DRAMA,
            ruleId = M5BytedanceDramaModule.RULE_SWIPE_HINT,
            viewId = "swipe_hint_tv",
            className = "TextView",
            normalizedText = "上滑继续看漫剧",
            quantizedBounds = "20,85,80,95",
        )
        val rec = com.adskip.pro.core.model.SkipHistoryRecord(
            id = 7L,
            timestamp = 100_000L,
            packageName = "com.kylin.read",
            appName = "红果免费漫剧",
            targetAppVersion = "7.4.0",
            activityName = "ShortSeriesActivity",
            moduleId = ModuleIds.BYTEDANCE_DRAMA,
            ruleId = M5BytedanceDramaModule.RULE_SWIPE_HINT,
            matchReason = "上滑提示: 上滑继续看漫剧",
            actionType = "GESTURE_SWIPE_UP",
            actionCoords = "swipe(650,2184->642,560)",
            signature = sig,
            contextSummary = "nodes=32/64 textLen=12",
            execOutcome = com.adskip.pro.core.model.ExecutionOutcome.INEFFECTIVE,
            failureDetail = "重复命中第 3 次仍未离开广告页",
        )
        val md = Desensitizer.buildActionFailedMarkdown(
            record = rec,
            userCategory = "已划动但仍卡在广告页",
            userNote = "联系 13800138000 测试",
            appVersion = "1.0.1",
            deviceInfo = "vivo V2338A",
            autoReported = true,
        )
        assertTrue(md.contains("INEFFECTIVE"))
        assertTrue(md.contains("重复命中第 3 次仍未离开广告页"))
        assertTrue(md.contains("系统自动无感诊断"))
        assertFalse(md.contains("13800138000"))
        assertTrue(md.contains("<phone>"))
    }

    @Test
    fun landscapeHongguoAdTriggersVisionEvenWithLongAdCopyAndProtectsPlayback() {
        val engine = createEngine()

        // 横屏红果广告即使包含超过 30 字的推广文案（且无正剧播放控件），仍应触发视觉截图探测
        val landscapeAd = makeSnapshot(
            pkg = "com.phoenix.read",
            screenW = 2800,
            screenH = 1260,
            hasVideoSurface = true,
            nodes = listOf(
                node(
                    0,
                    pkg = "com.phoenix.read",
                    text = "限时福利大放送，点击下方按钮立享超值好礼，精彩内容不容错过立即体验更多惊喜",
                    bounds = BoundsRect(200, 900, 2200, 1020),
                    clickable = false,
                ),
            ),
        )
        assertTrue(landscapeAd.isLandscape)
        assertTrue(landscapeAd.textLen > M5BytedanceDramaModule.SPARSE_MAX_TEXT_LEN)
        val out = engine.evaluate(landscapeAd, now = 10_000L)
        assertNull(out.decision)
        assertTrue("横屏无正剧控件时应触发视觉截图", out.needScreenshot)

        // 横屏红果正剧（出现倍速/选集）绝不触发视觉截图
        val landscapeDrama = makeSnapshot(
            pkg = "com.phoenix.read",
            screenW = 2800,
            screenH = 1260,
            hasVideoSurface = true,
            nodes = listOf(
                node(0, pkg = "com.phoenix.read", text = "倍速", bounds = BoundsRect(2200, 1100, 2320, 1180)),
                node(1, pkg = "com.phoenix.read", text = "选集", bounds = BoundsRect(2400, 1100, 2520, 1180)),
            ),
        )
        val dramaOut = engine.evaluate(landscapeDrama, now = 15_000L)
        assertNull(dramaOut.decision)
        assertFalse("横屏正剧不应触发视觉截图", dramaOut.needScreenshot)

        // 漏判报告应包含窗口与视觉诊断块
        val missedMd = Desensitizer.buildMissedAdMarkdown(
            snapshot = landscapeAd,
            appName = "红果免费短剧",
            targetAppVersion = "7.4.0",
            routeSummary = "mode=DEDICATED",
            userCategory = "插播/倒计时广告",
            userNote = "",
            appVersion = "1.0.3",
            deviceInfo = "vivo V2338A",
            diagnosticExtra = "windowFrame=2800x1260 displayMetrics=1260x2800 isLandscape=true",
        )
        assertTrue(missedMd.contains("### 窗口与视觉诊断"))
        assertTrue(missedMd.contains("windowFrame=2800x1260 displayMetrics=1260x2800"))
    }

    @Test
    fun m4TopRightUnlabeledIconIgnoresDenseFeedPagesButMatchesSparseAdOverlay() {
        val engine = createEngine()

        // 模拟小红书 / Google Play 正常信息流页：含推广字样(adCtx=true) + 右上角无字图标 + 可滚动/高文本量 -> 绝不误点
        val feedNodes = listOf(
            node(0, pkg = "com.xingin.xhs", text = "广告", bounds = BoundsRect(40, 1200, 120, 1250), clickable = false),
            node(1, pkg = "com.xingin.xhs", cls = "android.widget.FrameLayout", text = "", bounds = BoundsRect(1008, 294, 1155, 434), clickable = true),
            node(2, pkg = "com.xingin.xhs", text = "发现更多精彩图文与穿搭推荐，点击查看更多热门笔记内容与精选推荐列表展示文本超过八十字用于模拟正常信息流页面", bounds = BoundsRect(40, 500, 1100, 900), clickable = false),
        )
        val denseFeed = makeSnapshot("com.xingin.xhs", feedNodes, hasScrollable = true)
        assertNull("信息流页面绝不应触发右上角无字关闭图标误触", engine.evaluate(denseFeed, now = 10_000L).decision)

        // 模拟真实全屏插屏广告：非滚动、稀疏节点、含「广告」角标 + 右上角无字关闭图标 -> 正常命中
        val sparseAd = makeSnapshot(
            "com.demo.game",
            listOf(
                node(0, pkg = "com.demo.game", text = "广告", bounds = BoundsRect(40, 120, 120, 170), clickable = false),
                node(1, pkg = "com.demo.game", cls = "android.widget.ImageView", text = "", bounds = BoundsRect(1080, 120, 1180, 220), clickable = true),
            ),
            hasScrollable = false,
        )
        val adRes = engine.evaluate(sparseAd, now = 20_000L)
        assertEquals(M4ContextCloseModule.RULE_TOP_RIGHT_GEOM, adRes.decision?.ruleId)
    }
}
