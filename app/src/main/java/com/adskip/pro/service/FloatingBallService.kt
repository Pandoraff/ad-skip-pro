package com.adskip.pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.adskip.pro.AdSkipApp
import com.adskip.pro.MainActivity
import com.adskip.pro.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 侧边隐形细条（Edge Handle）+ 水滴分裂 Apple 液态玻璃扇形气泡菜单 + 调试浮层 + 前台保活服务：
 * - 平时自动吸附屏幕左/右边缘，仅露出 4dp×38dp 半透明胶囊细条；
 * - 单击细条：侧边条隐藏并从其精确屏幕中心以水滴分裂（AGSL Metaball）丝滑展开 4 枚液态玻璃气泡
 *   （暂停/开启、漏判、调试、主页），全程实时逐帧采样底层画面折射无跳变，背景 100% 清晰；
 * - 按住气泡拖拽手指：在相邻两枚气泡间连续渐变放大/缩小，间隔气泡不受影响，进入气泡选中阈值触发一次震动；
 * - 点击屏幕其他空白处：4 枚气泡反向液态融回侧边条并恢复显示；
 * - 长按细条：一键抓取漏识别广告；双击细条：快速打开主页。
 */
class FloatingBallService : Service() {

    private lateinit var wm: WindowManager
    private var displayManager: DisplayManager? = null
    private var handleHitArea: FrameLayout? = null
    private var handleBar: LiquidGlassHandleView? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var handleWm: WindowManager? = null
    private var handleOverlayType: Int = 0

    private var fanOverlay: LiquidGlassFanView? = null
    private var fanWm: WindowManager? = null
    private var fanBackdropBitmap: Bitmap? = null
    private var expandingToken = 0L
    private var debugView: TextView? = null
    private var debugWm: WindowManager? = null
    private var debugOverlayType: Int = 0
    private var lastNotifSkipEnabled: Boolean? = null

    private var dockedRight = true
    /** 竖向位置归一化比例（0f..1f），横竖屏切换后按比例自动贴合当前屏幕高度 */
    private var handleYRatio = -1f
    private var isDraggingHandle = false
    private var lastScreenW = 0
    private var lastScreenH = 0
    private var lastRotation = -1
    private var menuExpanded = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val repositionRunnable = Runnable {
        repositionForCurrentScreen(force = false, collapseOnChange = true)
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            mainHandler.removeCallbacks(repositionRunnable)
            repositionForCurrentScreen(force = false, collapseOnChange = true)
            // 部分 ROM（如 OriginOS）在旋转动画过渡帧才更新 WindowMetrics，补一次延迟复核确保贴边准确
            mainHandler.postDelayed(repositionRunnable, 160L)
            mainHandler.postDelayed(repositionRunnable, 380L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        displayManager = getSystemService(DISPLAY_SERVICE) as? DisplayManager
        displayManager?.registerDisplayListener(displayListener, mainHandler)
        ensureChannel()
        val prefs = AdSkipApp.instance.repository.prefs
        lastNotifSkipEnabled = prefs.adSkipEnabled
        startForeground(NOTIF_ID, buildNotification())
        attachOrUpdateOverlays()
        observeDebugState()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.removeCallbacks(repositionRunnable)
        repositionForCurrentScreen(force = true, collapseOnChange = true)
        mainHandler.postDelayed(repositionRunnable, 160L)
        mainHandler.postDelayed(repositionRunnable, 380L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        attachOrUpdateOverlays()
        updateNotificationIfChanged()
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        displayManager?.unregisterDisplayListener(displayListener)
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        collapseFanMenu(animated = false)
        detachHandle()
        detachDebugView()
        super.onDestroy()
    }

    private fun observeDebugState() {
        serviceScope.launch {
            AdSkipApp.instance.repository.liveDebug.collect { st ->
                val prefs = AdSkipApp.instance.repository.prefs
                if (!prefs.debugOverlayEnabled) {
                    if (debugView != null) detachDebugView()
                    return@collect
                }
                val tv = debugView ?: return@collect
                tv.visibility = View.VISIBLE
                val modeTag = if (!prefs.adSkipEnabled) "【仅调试·不执行】\n" else ""
                val visionLine = if (st.visionSummary.isNotBlank()) "\n视觉: ${st.visionSummary}" else ""
                tv.text = "${modeTag}pkg=${st.packageName} [${st.routeMode}]\n" +
                    "mods=${st.activeModules}\n" +
                    "${st.nodesSummary}\n" +
                    "→ ${st.decisionSummary}$visionLine"
            }
        }
    }

    /**
     * 优先使用无障碍服务自身的 WindowManager + TYPE_ACCESSIBILITY_OVERLAY：
     * - 无需 SYSTEM_ALERT_WINDOW，不会触发系统通知中心第一行「正在其他应用的上层显示…」提醒；
     * - 仅在无障碍服务未连接且已获悬浮窗权限时平滑回退到 TYPE_APPLICATION_OVERLAY。
     */
    private fun resolveOverlayTarget(): Pair<WindowManager, Int>? {
        val a11ySvc = AdSkipAccessibilityService.instance
        if (a11ySvc != null) {
            val a11yWm = a11ySvc.getSystemService(WINDOW_SERVICE) as? WindowManager
            if (a11yWm != null) {
                return a11yWm to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            }
        }
        return if (Settings.canDrawOverlays(this)) {
            wm to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            null
        }
    }

    private fun migrateOverlaysIfNeeded(targetWm: WindowManager, overlayType: Int) {
        if (handleHitArea != null && (handleWm !== targetWm || handleOverlayType != overlayType)) {
            collapseFanMenu(animated = false)
            detachHandle()
        }
        if (debugView != null && debugWm !== targetWm) {
            detachDebugView()
        }
    }

    private fun attachOrUpdateOverlays() {
        val target = resolveOverlayTarget() ?: run {
            collapseFanMenu(animated = false)
            detachHandle()
            detachDebugView()
            return
        }
        val (targetWm, overlayType) = target
        migrateOverlaysIfNeeded(targetWm, overlayType)
        val prefs = AdSkipApp.instance.repository.prefs

        if (handleHitArea == null) {
            val hitArea = FrameLayout(this).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            val bar = LiquidGlassHandleView(this)
            hitArea.addView(
                bar,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )

            val (screenW, screenH) = currentScreenSize(targetWm)
            lastScreenW = screenW
            lastScreenH = screenH
            lastRotation = currentDisplayRotation()
            if (handleYRatio < 0f) {
                val usable = (screenH - handleHeightPx() - handleSafeMarginY() * 2).coerceAtLeast(1)
                handleYRatio = ((dp(260) - handleSafeMarginY()).toFloat() / usable).coerceIn(0f, 1f)
            }
            val lp = WindowManager.LayoutParams(
                dp(22),
                dp(60),
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or if (dockedRight) Gravity.END else Gravity.START
                x = 0
                y = computeDockedY(screenH)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }

            bindHandleTouch(hitArea, lp)
            var usedWm = targetWm
            var usedType = overlayType
            val added = runCatching { targetWm.addView(hitArea, lp) }.isSuccess
            if (!added && overlayType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY && Settings.canDrawOverlays(this)) {
                lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                if (runCatching { wm.addView(hitArea, lp) }.isSuccess) {
                    usedWm = wm
                    usedType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    return
                }
            } else if (!added) {
                return
            }
            handleHitArea = hitArea
            handleBar = bar
            handleParams = lp
            handleWm = usedWm
            handleOverlayType = usedType
        }
        updateHandleAppearance()

        // 仅在开启调试浮层时挂载窗口，关闭时立即移除，避免多余叠加层常驻
        if (prefs.debugOverlayEnabled) {
            if (debugView == null) {
                val dbg = TextView(this).apply {
                    setTextColor(Color.parseColor("#E4E4E7"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#D918181B"))
                        cornerRadius = dp(12).toFloat()
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    visibility = View.VISIBLE
                    text = "调试浮层已开启，等待前台事件…"
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.END
                    x = dp(10)
                    y = dp(52)
                }
                val added = runCatching { targetWm.addView(dbg, lp) }.isSuccess
                if (added) {
                    debugView = dbg
                    debugWm = targetWm
                    debugOverlayType = overlayType
                } else if (overlayType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY && Settings.canDrawOverlays(this)) {
                    lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    if (runCatching { wm.addView(dbg, lp) }.isSuccess) {
                        debugView = dbg
                        debugWm = wm
                        debugOverlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    }
                }
            } else {
                debugView?.visibility = View.VISIBLE
            }
        } else {
            detachDebugView()
        }
    }

    private fun detachHandle() {
        val v = handleHitArea
        val ownerWm = handleWm ?: wm
        if (v != null) runCatching { ownerWm.removeView(v) }
        handleHitArea = null
        handleBar = null
        handleParams = null
        handleWm = null
        handleOverlayType = 0
    }

    private fun detachDebugView() {
        val v = debugView
        val ownerWm = debugWm ?: wm
        if (v != null) runCatching { ownerWm.removeView(v) }
        debugView = null
        debugWm = null
        debugOverlayType = 0
    }

    /** 先抓一张干净的底层屏幕快照用于液态玻璃实时折射，再从侧边条中心水滴分裂展开 4 枚液态玻璃气泡 */
    private fun requestExpandFanMenu() {
        if (menuExpanded) return
        if (resolveOverlayTarget() == null) return
        val token = ++expandingToken
        val svc = AdSkipAccessibilityService.instance
        if (svc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            showFanOverlay(null)
            return
        }

        var shown = false
        val fallback = Runnable {
            if (!shown && token == expandingToken && !menuExpanded) {
                shown = true
                showFanOverlay(null)
            }
        }
        mainHandler.postDelayed(fallback, 140L)

        svc.captureBackdropForLiquidGlass { bmp ->
            mainHandler.removeCallbacks(fallback)
            if (token != expandingToken) {
                runCatching { bmp?.recycle() }
                return@captureBackdropForLiquidGlass
            }
            if (!shown && !menuExpanded) {
                shown = true
                showFanOverlay(bmp)
            } else if (menuExpanded && bmp != null) {
                replaceBackdropBitmap(bmp)
                fanOverlay?.bindBackdrop(bmp)
            } else {
                runCatching { bmp?.recycle() }
            }
        }
    }

    private fun showFanOverlay(backdrop: Bitmap?) {
        if (menuExpanded) {
            runCatching { backdrop?.recycle() }
            return
        }
        val hLp = handleParams ?: run {
            runCatching { backdrop?.recycle() }
            return
        }
        val target = resolveOverlayTarget() ?: run {
            runCatching { backdrop?.recycle() }
            return
        }
        val (targetWm, overlayType) = target
        menuExpanded = true
        replaceBackdropBitmap(backdrop)

        val (screenW, screenH) = currentScreenSize(targetWm)

        // 精确读取侧边液态玻璃细条在屏幕上的真实中心坐标（消除状态栏/挖孔屏坐标偏差）
        val bar = handleBar
        val barLoc = IntArray(2)
        val anchorScreenX: Float
        val anchorScreenY: Float
        if (bar != null && bar.width > 0 && bar.height > 0) {
            bar.getLocationOnScreen(barLoc)
            val (cx, cy) = bar.capsuleCenterInView()
            anchorScreenX = barLoc[0] + cx
            anchorScreenY = barLoc[1] + cy
        } else {
            anchorScreenX = if (dockedRight) (screenW - dp(6)).toFloat() else dp(6).toFloat()
            anchorScreenY = (hLp.y + dp(30)).toFloat()
        }

        val prefs = AdSkipApp.instance.repository.prefs
        val actions = listOf(
            FanMenuAction(
                label = if (prefs.adSkipEnabled) "暂停" else "开启",
                iconRes = if (prefs.adSkipEnabled) R.drawable.ic_menu_pause else R.drawable.ic_menu_play,
                highlighted = !prefs.adSkipEnabled,
            ) {
                prefs.adSkipEnabled = !prefs.adSkipEnabled
                updateHandleAppearance()
                updateNotificationIfChanged()
                collapseFanMenu(animated = true)
                Toast.makeText(
                    this,
                    if (prefs.adSkipEnabled) "已开启自动跳过" else "已暂停自动跳过",
                    Toast.LENGTH_SHORT,
                ).show()
            },
            FanMenuAction(
                label = "漏判",
                iconRes = R.drawable.ic_menu_bug,
            ) {
                collapseFanMenu(animated = false)
                val ok = AdSkipAccessibilityService.instance?.captureMissedAdAndOpenReport() == true
                if (!ok) {
                    Toast.makeText(this, "未检测到可抓取的前台应用，正在打开主页", Toast.LENGTH_SHORT).show()
                    openMain()
                }
            },
            FanMenuAction(
                label = "调试",
                iconRes = R.drawable.ic_menu_terminal,
                highlighted = prefs.debugOverlayEnabled,
            ) {
                prefs.debugOverlayEnabled = !prefs.debugOverlayEnabled
                attachOrUpdateOverlays()
                collapseFanMenu(animated = true)
                Toast.makeText(
                    this,
                    if (prefs.debugOverlayEnabled) "已开启调试浮层" else "已关闭调试浮层",
                    Toast.LENGTH_SHORT,
                ).show()
            },
            FanMenuAction(
                label = "主页",
                iconRes = R.drawable.ic_menu_home,
            ) {
                collapseFanMenu(animated = false)
                openMain()
            },
        )

        val fanView = LiquidGlassFanView(
            context = this,
            actions = actions,
            dockedRight = dockedRight,
            anchorScreenX = anchorScreenX,
            anchorScreenY = anchorScreenY,
            screenW = screenW,
            screenH = screenH,
            onRequestDismiss = { collapseFanMenu(animated = true) },
            onCollapseComplete = { finishCollapseImmediate() },
        )
        if (backdrop != null && !backdrop.isRecycled) {
            fanView.bindBackdrop(backdrop)
        }

        val overlayLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }

        // 展开瞬间隐藏侧边条，由液态玻璃画布无缝承接侧边条水滴并分裂出 4 枚气泡
        handleHitArea?.visibility = View.INVISIBLE
        var usedFanWm = targetWm
        val added = runCatching { targetWm.addView(fanView, overlayLp) }.isSuccess
        if (!added && overlayType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY && Settings.canDrawOverlays(this)) {
            overlayLp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            if (runCatching { wm.addView(fanView, overlayLp) }.isSuccess) {
                usedFanWm = wm
            } else {
                menuExpanded = false
                replaceBackdropBitmap(null)
                updateHandleAppearance()
                return
            }
        } else if (!added) {
            menuExpanded = false
            replaceBackdropBitmap(null)
            updateHandleAppearance()
            return
        }
        fanOverlay = fanView
        fanWm = usedFanWm
        fanView.startExpandAnimation()
    }

    private fun replaceBackdropBitmap(newBmp: Bitmap?) {
        val old = fanBackdropBitmap
        fanBackdropBitmap = newBmp
        if (old != null && old !== newBmp) {
            runCatching { old.recycle() }
        }
    }

    private fun collapseFanMenu(animated: Boolean = false) {
        expandingToken++
        val view = fanOverlay
        if (animated && view != null) {
            view.startCollapseAnimation()
        } else {
            finishCollapseImmediate()
        }
    }

    private fun finishCollapseImmediate() {
        menuExpanded = false
        val overlay = fanOverlay
        val ownerWm = fanWm ?: wm
        fanOverlay = null
        fanWm = null
        if (overlay != null) {
            runCatching { ownerWm.removeViewImmediate(overlay) }
                .onFailure { runCatching { ownerWm.removeView(overlay) } }
        }
        replaceBackdropBitmap(null)
        // 水滴融回后仅在非本 App 前台且开启侧边条时恢复显示，避免叠加重影
        updateHandleAppearance()
    }

    private fun updateHandleAppearance() {
        val hit = handleHitArea ?: return
        val bar = handleBar ?: return
        val lp = handleParams ?: return
        val ownerWm = handleWm ?: wm
        val prefs = AdSkipApp.instance.repository.prefs
        val visible = prefs.floatingBallEnabled && !isAppForeground
        val enabled = prefs.adSkipEnabled

        if (!visible) {
            if (menuExpanded) collapseFanMenu(animated = false)
            hit.visibility = View.GONE
            hit.alpha = 0f
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            runCatching { ownerWm.updateViewLayout(hit, lp) }
            return
        }

        // 扇面展开或收起动画期间保持原侧边条隐身，绝不提前露出双层侧边条
        hit.visibility = if (menuExpanded) View.INVISIBLE else View.VISIBLE
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        hit.alpha = (prefs.ballAlpha / 100f).coerceIn(0.15f, 1f)
        if (!isDraggingHandle) {
            val (screenW, screenH) = currentScreenSize(ownerWm)
            lastScreenW = screenW
            lastScreenH = screenH
            lastRotation = currentDisplayRotation()
            applyDockedHandleLayout(lp, screenH)
        }
        bar.setVisualState(enabled = enabled, dockedRight = dockedRight)
        runCatching { ownerWm.updateViewLayout(hit, lp) }
    }

    private fun repositionForCurrentScreen(force: Boolean, collapseOnChange: Boolean) {
        if (isDraggingHandle) return
        val (screenW, screenH) = currentScreenSize()
        val rotation = currentDisplayRotation()
        val changed = screenW != lastScreenW || screenH != lastScreenH || rotation != lastRotation
        if (!force && !changed) return

        lastScreenW = screenW
        lastScreenH = screenH
        lastRotation = rotation
        if (collapseOnChange && changed && menuExpanded) {
            collapseFanMenu(animated = false)
        }
        updateHandleAppearance()
    }

    private fun applyDockedHandleLayout(lp: WindowManager.LayoutParams, screenH: Int) {
        // 使用 Gravity.END / Gravity.START 原生贴边，横竖屏与分辨率变化时绝不会漂移到屏幕中间
        lp.gravity = Gravity.TOP or if (dockedRight) Gravity.END else Gravity.START
        lp.x = 0
        lp.y = computeDockedY(screenH)
    }

    private fun computeDockedY(screenH: Int): Int {
        val margin = handleSafeMarginY()
        val maxY = (screenH - handleHeightPx() - margin).coerceAtLeast(margin)
        val usable = (maxY - margin).coerceAtLeast(0)
        val ratio = (if (handleYRatio < 0f) 0.35f else handleYRatio).coerceIn(0f, 1f)
        return (margin + ratio * usable).toInt().coerceIn(margin, maxY)
    }

    private fun handleWidthPx(): Int = dp(22)

    private fun handleHeightPx(): Int = dp(60)

    private fun handleSafeMarginY(): Int = dp(24)

    private fun bindHandleTouch(hitArea: View, lp: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var lastRawX = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var lastTapAt = 0L
        val screenLoc = IntArray(2)
        val longPressRunnable = Runnable {
            if (!moved) {
                collapseFanMenu(animated = false)
                val ok = AdSkipAccessibilityService.instance?.captureMissedAdAndOpenReport() == true
                if (!ok) {
                    Toast.makeText(this, "正在打开主界面（未检测到可抓取的前台 App）", Toast.LENGTH_SHORT).show()
                    openMain()
                }
            }
        }

        hitArea.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    lastRawX = ev.rawX
                    // 停靠态下 lp.x 为相对边缘偏移（0），拖拽起始坐标须取真实屏幕坐标
                    v.getLocationOnScreen(screenLoc)
                    startX = screenLoc[0]
                    startY = screenLoc[1]
                    moved = false
                    isDraggingHandle = false
                    handleBar?.setPressedVisual(true)
                    v.postDelayed(longPressRunnable, 550L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    lastRawX = ev.rawX
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        isDraggingHandle = true
                        v.removeCallbacks(longPressRunnable)
                        if (menuExpanded) collapseFanMenu(animated = false)
                    }
                    if (moved) {
                        val ownerWm = handleWm ?: wm
                        val (screenW, screenH) = currentScreenSize(ownerWm)
                        lp.gravity = Gravity.TOP or Gravity.START
                        lp.x = (startX + dx).coerceIn(0, (screenW - handleWidthPx()).coerceAtLeast(0))
                        lp.y = (startY + dy).coerceIn(0, (screenH - handleHeightPx()).coerceAtLeast(0))
                        runCatching { ownerWm.updateViewLayout(v, lp) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPressRunnable)
                    handleBar?.setPressedVisual(false)
                    if (moved) {
                        isDraggingHandle = false
                        val (screenW, screenH) = currentScreenSize()
                        val refX = if (ev.action == MotionEvent.ACTION_UP) ev.rawX else lastRawX
                        dockedRight = refX >= screenW / 2f
                        val margin = handleSafeMarginY()
                        val maxY = (screenH - handleHeightPx() - margin).coerceAtLeast(margin)
                        val usable = (maxY - margin).coerceAtLeast(1)
                        handleYRatio = ((lp.y - margin).toFloat() / usable).coerceIn(0f, 1f)
                        updateHandleAppearance()
                    } else if (ev.action == MotionEvent.ACTION_UP) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapAt < 320L) {
                            lastTapAt = 0L
                            collapseFanMenu(animated = false)
                            openMain()
                        } else {
                            lastTapAt = now
                            if (menuExpanded) collapseFanMenu(animated = true) else requestExpandFanMenu()
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun currentScreenSize(targetWm: WindowManager = handleWm ?: wm): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = targetWm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val p = Point()
            @Suppress("DEPRECATION")
            targetWm.defaultDisplay.getRealSize(p)
            p.x to p.y
        }
    }

    private fun currentDisplayRotation(): Int {
        return runCatching {
            val disp = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            disp?.rotation ?: run {
                @Suppress("DEPRECATION")
                wm.defaultDisplay.rotation
            }
        }.getOrDefault(-1)
    }

    private fun openMain() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        // 清理旧渠道与旧常驻通知，强制 OriginOS 等 ROM 刷新为新版圣诞帽米跳跳图标
        runCatching { nm.cancel(LEGACY_NOTIF_ID) }
        runCatching { nm.cancel(LEGACY_NOTIF_ID_V2) }
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_V2) }
        val ch = NotificationChannel(
            CHANNEL_ID,
            "米跳跳广告跳过常驻服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持无障碍后台稳定，并提供一键反馈未跳过广告入口"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun updateNotificationIfChanged() {
        val enabled = AdSkipApp.instance.repository.prefs.adSkipEnabled
        if (lastNotifSkipEnabled == enabled) return
        lastNotifSkipEnabled = enabled
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val prefs = AdSkipApp.instance.repository.prefs
        val openPending = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val reportPending = PendingIntent.getBroadcast(
            this,
            2,
            Intent(this, NotificationActionReceiver::class.java).setAction(ACTION_CAPTURE_MISSED),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_rice_xmas)
            .setColor(Color.parseColor("#10B981"))
            .setOnlyAlertOnce(true)
            .setContentTitle(if (prefs.adSkipEnabled) "米跳跳运行中" else "米跳跳已暂停")
            .setContentText("点击打开主界面，或点下方一键反馈漏跳")
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "反馈当前广告没跳过",
                    reportPending,
                ).build(),
            )
        return builder.build()
    }

    companion object {
        private const val LEGACY_CHANNEL_ID = "ad_skip_pro_fgs"
        private const val LEGACY_NOTIF_ID = 2001
        private const val LEGACY_CHANNEL_ID_V2 = "mitiaotiao_fgs_v2"
        private const val LEGACY_NOTIF_ID_V2 = 2002
        private const val CHANNEL_ID = "mitiaotiao_fgs_v3"
        private const val NOTIF_ID = 2003
        const val ACTION_CAPTURE_MISSED = "com.adskip.pro.ACTION_CAPTURE_MISSED"

        @Volatile
        private var instance: FloatingBallService? = null

        @Volatile
        var isAppForeground: Boolean = false
            private set

        /** 米跳跳主界面进入前台时自动隐藏侧边条，切出到其他应用或桌面时自动恢复 */
        fun setAppForeground(context: Context, foreground: Boolean) {
            isAppForeground = foreground
            val running = instance
            if (running != null) {
                running.mainHandler.post { running.updateHandleAppearance() }
            } else if (!foreground) {
                val prefs = AdSkipApp.instance.repository.prefs
                if ((prefs.floatingBallEnabled || prefs.debugOverlayEnabled) &&
                    (AdSkipAccessibilityService.instance != null || Settings.canDrawOverlays(context))
                ) {
                    startOrUpdate(context)
                }
            }
        }

        /** 无障碍连接后将浮层平滑迁移至 TYPE_ACCESSIBILITY_OVERLAY，彻底消除系统叠加层提醒 */
        fun onAccessibilityConnected(context: Context) {
            val running = instance
            if (running != null) {
                running.mainHandler.post {
                    running.attachOrUpdateOverlays()
                    running.updateNotificationIfChanged()
                }
            } else {
                startOrUpdate(context)
            }
        }

        /** 无障碍断开前清理挂载在其 WindowManager 上的浮层，防止窗口令牌失效 */
        fun onAccessibilityDisconnected() {
            val running = instance ?: return
            val cleanup = Runnable {
                if (running.handleOverlayType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
                    running.collapseFanMenu(animated = false)
                    running.detachHandle()
                }
                if (running.debugOverlayType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
                    running.detachDebugView()
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                cleanup.run()
            } else {
                running.mainHandler.post(cleanup)
            }
        }

        /** 仅在未运行时启动服务；已运行时不反复触发 onStartCommand 与通知刷新 */
        fun ensureRunning(context: Context) {
            val running = instance
            if (running != null) {
                running.mainHandler.post {
                    running.attachOrUpdateOverlays()
                    running.updateNotificationIfChanged()
                }
            } else {
                startOrUpdate(context)
            }
        }

        /** 滑块实时调整透明度等视觉属性时直接更新，避免刷通知 */
        fun updateHandleAppearanceIfRunning() {
            val running = instance ?: return
            running.mainHandler.post { running.updateHandleAppearance() }
        }

        fun startOrUpdate(context: Context) {
            val intent = Intent(context, FloatingBallService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { context.startForegroundService(intent) }
            } else {
                runCatching { context.startService(intent) }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBallService::class.java))
        }
    }
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == FloatingBallService.ACTION_CAPTURE_MISSED) {
            val ok = AdSkipAccessibilityService.instance?.captureMissedAdAndOpenReport() == true
            if (!ok) {
                Toast.makeText(context, "无障碍服务未就绪或当前无前台应用", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
