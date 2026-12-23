package com.adskip.pro.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.adskip.pro.AdSkipApp
import com.adskip.pro.MainActivity
import com.adskip.pro.PendingMissedReport
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.core.model.SkipHistoryRecord
import com.adskip.pro.core.policy.SystemProtection
import com.adskip.pro.core.vision.BottomHintBar
import com.adskip.pro.core.vision.OrangeButton
import com.adskip.pro.core.vision.Pillarbox
import com.adskip.pro.core.vision.RowSource
import com.adskip.pro.data.LiveDebugState
import java.util.concurrent.Executors

/**
 * 核心无障碍服务：
 * 串联 SinglePassSnapshotBuilder -> DetectionEngine -> ActionExecutor -> 7天历史记录；
 * 支持 Android 11+ 内存视觉兜底截图、断网保护、以及「一键抓取当前漏识别广告快照」。
 */
class AdSkipAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val visionExecutor = Executors.newSingleThreadExecutor()

    private var currentPackage = ""
    private var currentActivity = ""
    private var lastEventScanAt = 0L

    /** 跟踪最近一次已入库的操作，用于实效回检：若短时间内仍在同 App 重复命中同规则，说明上次操作未生效 */
    private var lastTrackedRecordId: Long = 0L
    private var lastTrackedPkg: String = ""
    private var lastTrackedRuleId: String = ""
    private var lastTrackedAtMs: Long = 0L
    private var lastTrackedRepeatCount: Int = 0
    @Volatile
    private var lastGestureCancelled: Boolean = false

    /** 记录已知会吞掉 ACTION_CLICK 的 (pkg|ruleId)，后续首次命中直接走真实触摸手势，不浪费开屏冷却时间 */
    private val gesturePreferredRules = mutableSetOf(
        "com.tencent.qqlive|m1_short_skip_word",
        "com.tencent.qqlive|m1_explicit_ad_close",
    )

    private val rescanRunnable = Runnable { runScan(fromSchedule = true) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "AdSkipAccessibilityService connected")
        KeepAliveManager.scheduleWatch(this)
        val prefs = AdSkipApp.instance.repository.prefs
        if (prefs.floatingBallEnabled || prefs.debugOverlayEnabled) {
            FloatingBallService.onAccessibilityConnected(this)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.w(TAG, "AdSkipAccessibilityService unbound, scheduling keep-alive restore")
        KeepAliveManager.restoreSoon(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        visionExecutor.shutdownNow()
        if (instance === this) {
            FloatingBallService.onAccessibilityDisconnected()
            instance = null
        }
        KeepAliveManager.restoreSoon(this)
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val repo = AdSkipApp.instance.repository
        val skipOn = repo.prefs.adSkipEnabled
        val debugOn = repo.prefs.debugOverlayEnabled
        if (!skipOn && !debugOn) return

        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }

        val eventPkg = event.packageName?.toString().orEmpty()
        if (eventPkg.isEmpty() || eventPkg == packageName) return

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val cls = event.className?.toString().orEmpty()
            if (SystemProtection.isRecentsClass(cls)) return
            if (eventPkg != currentPackage) {
                currentPackage = eventPkg
                currentActivity = cls
                mainHandler.removeCallbacks(rescanRunnable)
            } else if (cls.isNotEmpty() && !cls.startsWith("android.widget.")) {
                currentActivity = cls
            }
        }

        val now = SystemClock.uptimeMillis()
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastEventScanAt < 110L) {
            return
        }
        lastEventScanAt = now
        runScan(fromSchedule = false)
    }

    private fun runScan(fromSchedule: Boolean) {
        val repo = AdSkipApp.instance.repository
        val skipOn = repo.prefs.adSkipEnabled
        val debugOn = repo.prefs.debugOverlayEnabled
        if (!skipOn && !debugOn) return

        val (activePkg, roots) = collectActiveApplicationRoots()
        if (activePkg.isEmpty() || roots.isEmpty()) {
            roots.forEach { runCatching { it.recycle() } }
            return
        }

        if (activePkg != currentPackage) {
            currentPackage = activePkg
            currentActivity = ""
        }

        // O(1) 快速通道：白名单 / 系统保护应用绝不进入 BFS 遍历，0 开销放行
        val routePreview = repo.router.resolve(activePkg)
        if (routePreview.mode == AppPolicyMode.BYPASS && !debugOn) {
            roots.forEach { runCatching { it.recycle() } }
            return
        }

        val metrics = resources.displayMetrics
        val (frameW, frameH) = resolveFrameDimensions(roots, metrics.widthPixels, metrics.heightPixels)
        val now = SystemClock.uptimeMillis()
        val captured = try {
            SinglePassSnapshotBuilder.capture(
                roots = roots,
                packageName = activePkg,
                activityName = currentActivity,
                screenWidth = frameW,
                screenHeight = frameH,
                density = metrics.density,
                nowMs = now,
                collectHistogram = debugOn,
            )
        } catch (t: Throwable) {
            roots.forEach { runCatching { it.recycle() } }
            Log.e(TAG, "capture failed", t)
            return
        }

        try {
            val netOk = isNetworkConnected()
            val outcome = repo.engine.evaluate(
                snapshot = captured.snapshot,
                now = now,
                isNetworkConnected = netOk,
                dryRun = !skipOn,
            )

            if (debugOn) {
                val s = captured.snapshot
                repo.updateLiveDebug(
                    LiveDebugState(
                        packageName = s.packageName,
                        routeMode = outcome.routeMode.name,
                        activeModules = outcome.activeModuleIds.joinToString(","),
                        nodesSummary = "nodes=${s.nodes.size}/${s.totalVisitedNodes} text=${s.textLen} ad=${s.adContext} cd=${s.remainingCountdownSec ?: "-"} play=${s.hasPlaybackControls}",
                        decisionSummary = outcome.traceReason,
                        visionSummary = outcome.visionNote,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }

            // 执行命中动作并全量写入 7 天历史记录（包含操作失败与实效回检未生效）
            if (skipOn && outcome.decision != null) {
                val decision = outcome.decision
                val wallNow = System.currentTimeMillis()
                val isSameRuleRetry = lastTrackedRecordId > 0L &&
                    lastTrackedPkg == activePkg &&
                    lastTrackedRuleId == decision.ruleId &&
                    (wallNow - lastTrackedAtMs) in 500L..6_000L

                val ruleKey = "$activePkg|${decision.ruleId}"
                if (isSameRuleRetry) {
                    gesturePreferredRules.add(ruleKey)
                }
                val preferGesture = isSameRuleRetry || ruleKey in gesturePreferredRules
                val prevGestureCancelled = lastGestureCancelled
                lastGestureCancelled = false

                // 同规则重复命中或已知吞 ACTION_CLICK 的开屏 App，直接走拟人真实触摸手势并监听完成/取消回调
                val exec = ActionExecutor.execute(
                    service = this,
                    decision = decision,
                    capturedTree = captured,
                    preferGestureTap = preferGesture,
                    onGestureResult = { completed ->
                        if (!completed) {
                            lastGestureCancelled = true
                            Log.w(TAG, "Gesture tap CANCELLED by system pkg=$activePkg rule=${decision.ruleId}")
                        }
                    },
                )
                Log.i(TAG, "Action ${exec.actualActionType} (${exec.success}) pkg=$activePkg rule=${decision.ruleId} reason=${decision.reason} detail=${exec.failureDetail}")

                if (isSameRuleRetry) {
                    // 短时间内同规则再次命中：说明前一次动作未把广告划走/关掉，更新前一条历史为「未生效」并累计重试次数，避免刷屏
                    lastTrackedRepeatCount++
                    lastTrackedAtMs = wallNow
                    val detail = buildString {
                        append("重复命中第 ${lastTrackedRepeatCount + 1} 次仍未离开广告页(已升级=${exec.actualActionType})")
                        if (prevGestureCancelled) append(" | 上次手势被系统取消(onCancelled)")
                        if (exec.failureDetail.isNotBlank()) append(" | ${exec.failureDetail}")
                    }
                    repo.markHistoryIneffectiveAsync(lastTrackedRecordId, detail, lastTrackedRepeatCount)
                } else {
                    val (appName, appVer) = repo.resolveAppMeta(activePkg)
                    val s = captured.snapshot
                    val visionBrief = outcome.visionNote.ifBlank { repo.engine.describeLatestVisionProbe(now) }
                    val summary = "frame=${s.screenWidth}x${s.screenHeight} dm=${metrics.widthPixels}x${metrics.heightPixels} " +
                        "landscape=${s.isLandscape} nodes=${s.nodes.size}/${s.totalVisitedNodes} textLen=${s.textLen} " +
                        "adCtx=${s.adContext} cd=${s.remainingCountdownSec ?: "-"} surface=${s.hasVideoSurface} " +
                        "vision=[$visionBrief]"
                    val execOutcome = if (exec.success) {
                        com.adskip.pro.core.model.ExecutionOutcome.SUCCESS
                    } else {
                        com.adskip.pro.core.model.ExecutionOutcome.ACTION_FAILED
                    }
                    lastTrackedPkg = activePkg
                    lastTrackedRuleId = decision.ruleId
                    lastTrackedAtMs = wallNow
                    lastTrackedRepeatCount = 0
                    lastTrackedRecordId = 0L
                    repo.recordSkipAsync(
                        SkipHistoryRecord(
                            timestamp = wallNow,
                            packageName = activePkg,
                            appName = appName,
                            targetAppVersion = appVer,
                            activityName = currentActivity,
                            moduleId = decision.moduleId,
                            ruleId = decision.ruleId,
                            matchReason = decision.reason,
                            actionType = exec.actualActionType,
                            actionCoords = exec.coordsDesc,
                            signature = decision.signature,
                            contextSummary = summary,
                            execOutcome = execOutcome,
                            failureDetail = exec.failureDetail,
                        ),
                    ) { insertedId ->
                        if (lastTrackedPkg == activePkg && lastTrackedRuleId == decision.ruleId) {
                            lastTrackedRecordId = insertedId
                        }
                    }
                }
            }

            // 视觉兜底截图请求（仅专属挂载了 M6 的 App 会走到这里）
            if (outcome.needScreenshot) {
                requestVisionScreenshot(now)
            }

            // 倒计时 / 持久性确认 / 补扫链定时复扫
            val delay = outcome.rescheduleAfterMs
            if (delay != null && delay > 0L) {
                mainHandler.removeCallbacks(rescanRunnable)
                mainHandler.postDelayed(rescanRunnable, delay)
            }
        } catch (t: Throwable) {
            // 保护无障碍服务绝不因异常崩溃被系统自动关闭
            Log.e(TAG, "scan error (fromSchedule=$fromSchedule)", t)
        } finally {
            captured.recycleAll()
        }
    }

    private fun requestVisionScreenshot(now: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val probe = AdSkipApp.instance.repository.engine.screenshotProbe
        if (!probe.allowsRequest(now)) return
        probe.markRequested(now)

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            visionExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    var hwBitmap: Bitmap? = null
                    var swBitmap: Bitmap? = null
                    try {
                        val buffer = screenshot.hardwareBuffer
                        hwBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        buffer.close()
                        if (hwBitmap == null) {
                            probe.markFailed()
                            return
                        }
                        swBitmap = toSoftwareSrgb(hwBitmap)
                        val bmp = swBitmap ?: run {
                            probe.markFailed()
                            return
                        }
                        val w = bmp.width
                        val h = bmp.height
                        val rowSource = RowSource { y, out -> bmp.getPixels(out, 0, w, 0, y, w, 1) }
                        val pillar = Pillarbox.detect(w, h, rowSource)
                        val orange = OrangeButton.detect(w, h, rowSource)
                        val hint = BottomHintBar.detect(w, h, rowSource)
                        probe.publish(orange, hint, pillar, SystemClock.uptimeMillis())
                        mainHandler.post {
                            mainHandler.removeCallbacks(rescanRunnable)
                            mainHandler.postDelayed(rescanRunnable, 80L)
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "vision screenshot analysis failed", t)
                        probe.markFailed()
                    } finally {
                        runCatching { swBitmap?.recycle() }
                        runCatching { hwBitmap?.recycle() }
                    }
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "takeScreenshot failed code=$errorCode")
                    probe.markFailed()
                }
            },
        )
    }

    /**
     * 为液态玻璃气泡菜单抓取当前屏幕底层画面（缩放至 0.5x 降低内存与 GPU 上传延迟），
     * 仅在用户主动点击侧边细条展开扇面菜单时触发一次，收起时立即 recycle。
     */
    fun captureBackdropForLiquidGlass(onReady: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onReady(null)
            return
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                visionExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hwBitmap: Bitmap? = null
                        var swBitmap: Bitmap? = null
                        try {
                            val buffer = screenshot.hardwareBuffer
                            hwBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            buffer.close()
                            if (hwBitmap == null) {
                                mainHandler.post { onReady(null) }
                                return
                            }
                            swBitmap = toSoftwareSrgb(hwBitmap)
                            val bmp = swBitmap ?: run {
                                mainHandler.post { onReady(null) }
                                return
                            }
                            val targetW = (bmp.width / 2).coerceAtLeast(1)
                            val targetH = (bmp.height / 2).coerceAtLeast(1)
                            val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
                            if (scaled !== bmp) {
                                runCatching { bmp.recycle() }
                                swBitmap = null
                            }
                            mainHandler.post { onReady(scaled) }
                        } catch (t: Throwable) {
                            Log.w(TAG, "captureBackdropForLiquidGlass failed", t)
                            mainHandler.post { onReady(null) }
                        } finally {
                            runCatching { swBitmap?.recycle() }
                            runCatching { hwBitmap?.recycle() }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        mainHandler.post { onReady(null) }
                    }
                },
            )
        } catch (t: Throwable) {
            Log.w(TAG, "captureBackdropForLiquidGlass exception", t)
            mainHandler.post { onReady(null) }
        }
    }

    /**
     * 一键抓取当前前台「漏识别广告」的脱敏结构快照，并拉起主界面上报弹窗。
     */
    fun captureMissedAdAndOpenReport(): Boolean {
        val (activePkg, roots) = collectActiveApplicationRoots()
        if (activePkg.isEmpty() || roots.isEmpty()) {
            roots.forEach { runCatching { it.recycle() } }
            return false
        }
        val repo = AdSkipApp.instance.repository
        val metrics = resources.displayMetrics
        val (frameW, frameH) = resolveFrameDimensions(roots, metrics.widthPixels, metrics.heightPixels)
        val now = SystemClock.uptimeMillis()
        val captured = SinglePassSnapshotBuilder.capture(
            roots = roots,
            packageName = activePkg,
            activityName = currentActivity,
            screenWidth = frameW,
            screenHeight = frameH,
            density = metrics.density,
            nowMs = now,
            collectHistogram = true,
        )
        return try {
            val route = repo.router.resolve(activePkg)
            val dryOutcome = repo.engine.evaluate(
                snapshot = captured.snapshot,
                now = now,
                isNetworkConnected = isNetworkConnected(),
                dryRun = true,
            )
            val (appName, appVer) = repo.resolveAppMeta(activePkg)
            val diagExtra = buildString {
                appendLine("windowFrame=${frameW}x${frameH} displayMetrics=${metrics.widthPixels}x${metrics.heightPixels} isLandscape=${captured.snapshot.isLandscape}")
                appendLine("visionOutcome=${dryOutcome.visionNote.ifBlank { "-" }}")
                appendLine("latestVisionProbe=${repo.engine.describeLatestVisionProbe(now)}")
                appendLine("windows=${describeVisibleWindows()}")
            }.trimEnd()
            AdSkipApp.pendingMissedReport = PendingMissedReport(
                snapshot = captured.snapshot,
                appName = appName,
                targetAppVersion = appVer,
                routeSummary = "mode=${route.mode} modules=${route.modules.map { it.moduleId }} | ${dryOutcome.traceReason}",
                capturedAt = System.currentTimeMillis(),
                diagnosticExtra = diagExtra,
            )
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_OPEN_MISSED_REPORT, true)
            }
            startActivity(intent)
            true
        } finally {
            captured.recycleAll()
        }
    }

    /**
     * 采集当前活动应用窗口的根节点，同时规避系统界面、多任务界面及自身窗口。
     */
    private fun collectActiveApplicationRoots(): Pair<String, List<AccessibilityNodeInfo>> {
        val appRoots = mutableListOf<AccessibilityNodeInfo>()
        var activePkg = ""
        val allWindows = windows
        if (allWindows != null) {
            // 若系统保护窗口（如最近任务/控制中心）正处于激活聚焦态，直接放弃本轮扫描防误触
            for (win in allWindows) {
                if (win.isActive || win.isFocused) {
                    val root = win.root
                    if (root != null) {
                        val pkg = root.packageName?.toString().orEmpty()
                        if (pkg != packageName && SystemProtection.isSystemProtected(pkg, packageName)) {
                            runCatching { root.recycle() }
                            return "" to emptyList()
                        }
                        runCatching { root.recycle() }
                    }
                }
            }

            // 第一遍：确定当前活跃/聚焦的应用包名
            for (win in allWindows) {
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                if (!win.isActive && !win.isFocused) continue
                val root = win.root ?: continue
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg.isEmpty() || pkg == packageName) {
                    runCatching { root.recycle() }
                    continue
                }
                if (activePkg.isEmpty()) activePkg = pkg
                appRoots.add(root)
            }

            // 第二遍：补充同包名的非活跃应用浮层窗口（例如横屏广告叠加层/WebView弹窗），避免漏采
            if (activePkg.isNotEmpty()) {
                for (win in allWindows) {
                    if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                    if (win.isActive || win.isFocused) continue
                    val root = win.root ?: continue
                    val pkg = root.packageName?.toString().orEmpty()
                    if (pkg == activePkg) {
                        appRoots.add(root)
                    } else {
                        runCatching { root.recycle() }
                    }
                }
            }
        }
        if (appRoots.isEmpty()) {
            val root = rootInActiveWindow
            if (root != null) {
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg.isNotEmpty() && pkg != packageName) {
                    activePkg = pkg
                    appRoots.add(root)
                } else {
                    runCatching { root.recycle() }
                }
            }
        }
        return activePkg to appRoots
    }

    /**
     * 优先从活动应用窗口根节点的屏幕边界推导当前坐标系宽高（横竖屏实时准确，与节点坐标同系）；
     * Android/OriginOS 上无障碍服务的 resources.displayMetrics 在前台 App 旋转横屏时经常仍停留在竖屏宽高。
     */
    private fun resolveFrameDimensions(
        roots: List<AccessibilityNodeInfo>,
        fallbackW: Int,
        fallbackH: Int,
    ): Pair<Int, Int> {
        val rect = Rect()
        for (root in roots) {
            runCatching { root.getBoundsInScreen(rect) }
            if (!rect.isEmpty && rect.width() > 0 && rect.height() > 0) {
                return rect.width() to rect.height()
            }
        }
        return fallbackW to fallbackH
    }

    /** 将硬件截图拷贝为 sRGB 软件位图，避免广色域 OLED（Display-P3）导致橙色/暗色像素阈值偏移 */
    private fun toSoftwareSrgb(hw: Bitmap): Bitmap? {
        val soft = runCatching { hw.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        if (soft.colorSpace == srgb) return soft
        return try {
            val out = Bitmap.createBitmap(soft.width, soft.height, Bitmap.Config.ARGB_8888, false, srgb)
            Canvas(out).drawBitmap(soft, 0f, 0f, null)
            soft.recycle()
            out
        } catch (t: Throwable) {
            Log.w(TAG, "convert to sRGB failed (${soft.colorSpace}), fallback to original", t)
            soft
        }
    }

    /** 汇总当前所有可见窗口的脱敏元信息，用于排查多窗口浮层与横竖屏坐标系错位 */
    private fun describeVisibleWindows(): String {
        val allWindows = runCatching { windows }.getOrNull() ?: return "unavailable"
        if (allWindows.isEmpty()) return "empty"
        val rect = Rect()
        return allWindows.take(8).joinToString("; ") { win ->
            val typeTag = when (win.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> "APP"
                AccessibilityWindowInfo.TYPE_SYSTEM -> "SYS"
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "IME"
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "A11Y"
                else -> "T${win.type}"
            }
            val flags = buildList {
                if (win.isActive) add("act")
                if (win.isFocused) add("foc")
            }.joinToString(",")
            runCatching { win.getBoundsInScreen(rect) }
            val root = runCatching { win.root }.getOrNull()
            val pkg = root?.packageName?.toString().orEmpty().ifEmpty { "-" }
            runCatching { root?.recycle() }
            "$typeTag[$flags] $pkg ${rect.width()}x${rect.height()}"
        }
    }

    private fun isNetworkConnected(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        private const val TAG = "AdSkipProSvc"

        @Volatile
        var instance: AdSkipAccessibilityService? = null
            private set
    }
}
