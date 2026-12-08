package com.adskip.pro.core.detect

import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.UiSnapshot
import com.adskip.pro.core.policy.AppPolicyRouter
import com.adskip.pro.core.policy.ResolvedRoute
import com.adskip.pro.core.policy.SuppressionMatcher
import com.adskip.pro.core.rules.DetectionContext
import com.adskip.pro.core.rules.M5BytedanceDramaModule
import com.adskip.pro.core.rules.ModuleIds

/**
 * 单轮引擎评估的结构化产出：供无障碍服务执行动作、调度重试，也供调试浮层和漏判上报直接消费。
 */
data class EngineOutcome(
    val decision: MatchDecision? = null,
    val suppressedByRuleId: Long? = null,
    val needScreenshot: Boolean = false,
    val rescheduleAfterMs: Long? = null,
    val routeMode: AppPolicyMode,
    val activeModuleIds: List<String>,
    val traceReason: String,
    val visionNote: String = "",
)

/**
 * 纯 Kotlin 检测编排引擎：
 * 路由 -> 分层短路执行 RuleModule -> 误识别豁免校验 -> 倒计时/持久性/冷却门控 -> 视觉兜底裁决。
 */
class DetectionEngine(
    val router: AppPolicyRouter,
    val suppressionMatcher: SuppressionMatcher,
    val swipeChain: AdSwipeChain = AdSwipeChain(),
    val cooldown: ActionCooldown = ActionCooldown(),
    val persistenceGate: PersistenceGate = PersistenceGate(),
    val countdownPredictor: CountdownPredictor = CountdownPredictor(),
    val screenshotProbe: ScreenshotProbe = ScreenshotProbe(),
    val screenshotArbiter: ScreenshotArbiter = ScreenshotArbiter(),
) {
    private var lastPackageName: String = ""

    fun onPackageChanged(newPackage: String) {
        if (newPackage != lastPackageName) {
            lastPackageName = newPackage
            swipeChain.reset()
            persistenceGate.clear()
            countdownPredictor.clear()
            screenshotArbiter.resetCounts()
            screenshotProbe.resetAll()
        }
    }

    fun evaluate(
        snapshot: UiSnapshot,
        now: Long,
        isNetworkConnected: Boolean = true,
        dryRun: Boolean = false,
    ): EngineOutcome {
        onPackageChanged(snapshot.packageName)
        swipeChain.resetIfStale(now)

        val route = router.resolve(snapshot.packageName)
        if (route.mode == AppPolicyMode.BYPASS || (route.modules.isEmpty() && !route.visionEnabled)) {
            return EngineOutcome(
                routeMode = route.mode,
                activeModuleIds = emptyList(),
                traceReason = "白名单免检放行",
            )
        }

        val moduleIds = route.modules.map { it.moduleId }

        // 断网保护：离线加载页容易 0 字，暂停执行防误划
        if (!isNetworkConnected) {
            persistenceGate.clear()
            return EngineOutcome(
                routeMode = route.mode,
                activeModuleIds = moduleIds,
                traceReason = "断网保护：暂停跳过",
            )
        }

        // 1) 按 CostTier 升序短路遍历节点模块（L1 -> L2）
        val ctx = DetectionContext(
            snapshot = snapshot,
            disabledRuleIds = route.disabledRuleIds,
            customKeywords = route.customKeywords,
        )

        var rawDecision: MatchDecision? = null
        for (module in route.modules) {
            if (module.moduleId == ModuleIds.VISION_FALLBACK) continue
            val hit = module.evaluate(ctx)
            if (hit != null) {
                rawDecision = hit
                break
            }
        }

        // 2) 若节点模块命中，先查误识别豁免表（O(1) 内存放行）
        if (rawDecision != null) {
            val suppressed = suppressionMatcher.findMatchingSuppression(rawDecision.signature)
            if (suppressed != null) {
                persistenceGate.clear()
                return EngineOutcome(
                    suppressedByRuleId = suppressed.id,
                    routeMode = route.mode,
                    activeModuleIds = moduleIds,
                    traceReason = "已豁免放行(${rawDecision.ruleId}): ${suppressed.note.ifEmpty { "误识别标记" }}",
                )
            }

            // 持久性确认（稀疏树等缺失型判据需连续 800ms 成立）
            if (rawDecision.requirePersistence) {
                val waitMs = persistenceGate.observe(now, active = true)
                if (waitMs != null) {
                    return EngineOutcome(
                        rescheduleAfterMs = waitMs.coerceAtLeast(150L),
                        routeMode = route.mode,
                        activeModuleIds = moduleIds,
                        traceReason = "持久性确认中(${rawDecision.reason}) 剩 ${waitMs}ms",
                    )
                }
            } else {
                persistenceGate.clear()
            }

            // 冷却 / 补扫链判定
            val canRetrySwipe = rawDecision.actionKind == ActionKind.SWIPE_UP && swipeChain.allowsRetry(now)
            if (!cooldown.allows(now) && !canRetrySwipe) {
                return EngineOutcome(
                    rescheduleAfterMs = cooldown.remaining(now),
                    routeMode = route.mode,
                    activeModuleIds = moduleIds,
                    traceReason = "冷却中(${rawDecision.reason}) 剩 ${cooldown.remaining(now)}ms",
                )
            }

            if (!dryRun) {
                val nextRescan = if (rawDecision.actionKind == ActionKind.SWIPE_UP) {
                    swipeChain.onSwipe(now)
                } else {
                    swipeChain.reset()
                    null
                }
                cooldown.arm(now, rawDecision.longCooldown, route.cooldownMs)
                persistenceGate.clear()
                screenshotArbiter.resetCounts()
                return EngineOutcome(
                    decision = rawDecision,
                    rescheduleAfterMs = nextRescan,
                    routeMode = route.mode,
                    activeModuleIds = moduleIds,
                    traceReason = "命中 ${rawDecision.moduleId}/${rawDecision.ruleId}: ${rawDecision.reason}",
                )
            } else {
                return EngineOutcome(
                    decision = rawDecision,
                    routeMode = route.mode,
                    activeModuleIds = moduleIds,
                    traceReason = "【仅调试】命中 ${rawDecision.ruleId}: ${rawDecision.reason}",
                )
            }
        }

        // 未命中任何节点规则 -> 清空持久性确认
        persistenceGate.clear()

        // 3) 滑动锁 / 倒计时等待预测：清冷却并按倒计时归零时刻精准重扫
        if (snapshot.hasSwipeLock || (snapshot.hasCountdown && !snapshot.hasUpcomingAd && !snapshot.hasPlaybackControls)) {
            cooldown.clear()
            swipeChain.reset()
            val wait = countdownPredictor.observe(now, snapshot.remainingCountdownSec) ?: 800L
            return EngineOutcome(
                rescheduleAfterMs = wait.coerceIn(300L, 2_000L),
                routeMode = route.mode,
                activeModuleIds = moduleIds,
                traceReason = "倒计时等待中(剩 ${snapshot.remainingCountdownSec ?: "?"}s)",
            )
        } else {
            countdownPredictor.clear()
        }

        // 4) L3 视觉像素兜底（仅专属挂载了 M6 且页面读不到文字/横屏模糊态时触发）
        if (route.visionEnabled && !snapshot.hasPlaybackControls && !snapshot.hasUpcomingAd) {
            return evaluateVision(snapshot, route, now, dryRun, moduleIds)
        }

        screenshotArbiter.resetCounts()
        return EngineOutcome(
            routeMode = route.mode,
            activeModuleIds = moduleIds,
            traceReason = "未命中广告规则",
        )
    }

    private fun evaluateVision(
        snapshot: UiSnapshot,
        route: ResolvedRoute,
        now: Long,
        dryRun: Boolean,
        moduleIds: List<String>,
    ): EngineOutcome {
        val contentless = snapshot.textLen <= M5BytedanceDramaModule.SPARSE_MAX_TEXT_LEN && !snapshot.hasVideoSurface
        // 横屏全屏广告常带有超过 30 字的推广/说明文案，外层已通过 !hasPlaybackControls && !hasUpcomingAd 保护正剧，
        // 因此横屏模糊态不再限制 textLen <= 30，确保 Pillarbox / OrangeButton 主策略正常触发。
        val landscapeAmbiguous = snapshot.isLandscape
        val ambiguity = Ambiguity(landscape = landscapeAmbiguous, contentless = contentless)

        if (!ambiguity.any) {
            screenshotArbiter.resetCounts()
            return EngineOutcome(
                routeMode = route.mode,
                activeModuleIds = moduleIds,
                traceReason = "未命中广告规则",
            )
        }

        val probeFrame = screenshotProbe.last
        if (probeFrame != null && screenshotProbe.isFresh(now)) {
            val eval = screenshotArbiter.evaluate(probeFrame, ambiguity, route.disabledRuleIds)
            if (eval.fired != null) {
                val fired = eval.fired
                val decision = MatchDecision(
                    moduleId = ModuleIds.VISION_FALLBACK,
                    ruleId = fired.ruleId,
                    reason = fired.reason,
                    actionKind = ActionKind.SWIPE_UP,
                    immediate = true,
                    longCooldown = true,
                    signature = NodeSignature.fromNode(snapshot, ModuleIds.VISION_FALLBACK, fired.ruleId, null),
                )
                val suppressed = suppressionMatcher.findMatchingSuppression(decision.signature)
                if (suppressed != null) {
                    return EngineOutcome(
                        suppressedByRuleId = suppressed.id,
                        routeMode = route.mode,
                        activeModuleIds = moduleIds,
                        traceReason = "视觉判据已豁免(${fired.ruleId})",
                        visionNote = eval.summary,
                    )
                }
                if (!cooldown.allows(now)) {
                    return EngineOutcome(
                        rescheduleAfterMs = cooldown.remaining(now),
                        routeMode = route.mode,
                        activeModuleIds = moduleIds,
                        traceReason = "视觉命中冷却中(${fired.reason})",
                        visionNote = eval.summary,
                    )
                }
                if (!dryRun) {
                    screenshotProbe.consume()
                    val nextRescan = swipeChain.onSwipe(now)
                    cooldown.arm(now, longCooldown = true, customIntervalMs = route.cooldownMs)
                    return EngineOutcome(
                        decision = decision,
                        rescheduleAfterMs = nextRescan,
                        routeMode = route.mode,
                        activeModuleIds = moduleIds,
                        traceReason = "视觉命中 ${fired.ruleId}: ${fired.reason}",
                        visionNote = eval.summary,
                    )
                } else {
                    return EngineOutcome(
                        decision = decision,
                        routeMode = route.mode,
                        activeModuleIds = moduleIds,
                        traceReason = "【仅调试】视觉命中 ${fired.ruleId}",
                        visionNote = eval.summary,
                    )
                }
            }
            if (eval.needConfirm) {
                return EngineOutcome(
                    needScreenshot = screenshotProbe.allowsRequest(now),
                    rescheduleAfterMs = screenshotProbe.retryDelayMs,
                    routeMode = route.mode,
                    activeModuleIds = moduleIds,
                    traceReason = "视觉初次命中，待二次截图确认",
                    visionNote = eval.summary,
                )
            }
            val pollWait = screenshotProbe.takePoll(now, cooldown.nextAllowedAt)
            return EngineOutcome(
                needScreenshot = pollWait != null && screenshotProbe.allowsRequest(now),
                rescheduleAfterMs = pollWait,
                routeMode = route.mode,
                activeModuleIds = moduleIds,
                traceReason = "视觉未命中(持续低频观测)",
                visionNote = eval.summary,
            )
        }

        val canReq = screenshotProbe.allowsRequest(now)
        return EngineOutcome(
            needScreenshot = canReq,
            rescheduleAfterMs = screenshotProbe.retryDelayMs,
            routeMode = route.mode,
            activeModuleIds = moduleIds,
            traceReason = if (canReq) "发起视觉兜底截图" else "等待视觉截图结果",
        )
    }

    /** 汇总最近一次视觉截屏探测的原始证据（用于漏判与失败上报诊断，零隐私风险） */
    fun describeLatestVisionProbe(now: Long): String {
        val frame = screenshotProbe.last ?: return "none"
        val resultAt = screenshotProbe.resultAt
        val ageStr = if (resultAt > 0L) "${(now - resultAt).coerceAtLeast(0L)}ms" else "consumed"
        return "seq=${frame.seq} age=$ageStr | pillar=${frame.pillar.describe()} | " +
            "orange=${frame.orange.describe()} | hint=${frame.hint.describe()}"
    }
}
