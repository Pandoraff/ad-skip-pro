package com.adskip.pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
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
 * 侧边隐形细条（Edge Handle）+ 弧形扇面真毛玻璃气泡菜单 + 调试浮层 + 前台保活服务：
 * - 平时自动吸附屏幕左/右边缘，仅露出 4dp×38dp 半透明胶囊细条；
 * - 单击细条：以弧形扇面在细条侧边周围展开 4 枚 2 字带图标的真毛玻璃气泡（暂停/开启、漏判、调试、主页）；
 * - 点击屏幕其他任意区域：立刻收起扇面菜单；
 * - 长按细条：直接一键抓取漏识别广告；双击细条：快速打开主页。
 */
class FloatingBallService : Service() {

    private data class FanAction(
        val label: String,
        val iconRes: Int,
        val highlighted: Boolean = false,
        val onClick: () -> Unit,
    )

    private lateinit var wm: WindowManager
    private var handleHitArea: FrameLayout? = null
    private var handleBar: View? = null
    private var handleParams: WindowManager.LayoutParams? = null

    private var dismissScrim: View? = null
    private val fanPillViews = mutableListOf<View>()
    private var debugView: TextView? = null

    private var dockedRight = true
    private var menuExpanded = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        ensureChannel()
        startForeground(NOTIF_ID, buildNotification())
        attachOrUpdateOverlays()
        observeDebugState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        attachOrUpdateOverlays()
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification())
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        collapseFanMenu()
        detachView(handleHitArea)
        detachView(debugView)
        handleHitArea = null
        handleBar = null
        debugView = null
        super.onDestroy()
    }

    private fun observeDebugState() {
        serviceScope.launch {
            AdSkipApp.instance.repository.liveDebug.collect { st ->
                val tv = debugView ?: return@collect
                val prefs = AdSkipApp.instance.repository.prefs
                tv.visibility = if (prefs.debugOverlayEnabled) View.VISIBLE else View.GONE
                if (prefs.debugOverlayEnabled) {
                    val modeTag = if (!prefs.adSkipEnabled) "【仅调试·不执行】\n" else ""
                    val visionLine = if (st.visionSummary.isNotBlank()) "\n视觉: ${st.visionSummary}" else ""
                    tv.text = "${modeTag}pkg=${st.packageName} [${st.routeMode}]\n" +
                        "mods=${st.activeModules}\n" +
                        "${st.nodesSummary}\n" +
                        "→ ${st.decisionSummary}$visionLine"
                }
            }
        }
    }

    private fun attachOrUpdateOverlays() {
        if (!Settings.canDrawOverlays(this)) return
        val prefs = AdSkipApp.instance.repository.prefs
        val overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        if (handleHitArea == null) {
            val hitArea = FrameLayout(this).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            val bar = View(this)
            hitArea.addView(
                bar,
                FrameLayout.LayoutParams(dp(4), dp(38), Gravity.CENTER_VERTICAL or Gravity.END).apply {
                    marginEnd = dp(2)
                },
            )

            val (screenW, _) = currentScreenSize()
            val lp = WindowManager.LayoutParams(
                dp(18),
                dp(52),
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (screenW - dp(18)).coerceAtLeast(0)
                y = dp(260)
            }

            bindHandleTouch(hitArea, lp)
            runCatching { wm.addView(hitArea, lp) }
            handleHitArea = hitArea
            handleBar = bar
            handleParams = lp
        }
        updateHandleAppearance()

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
                visibility = if (prefs.debugOverlayEnabled) View.VISIBLE else View.GONE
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
            runCatching { wm.addView(dbg, lp) }
            debugView = dbg
        } else {
            debugView?.visibility = if (prefs.debugOverlayEnabled) View.VISIBLE else View.GONE
        }
    }

    private fun expandFanMenu() {
        if (menuExpanded) return
        if (!Settings.canDrawOverlays(this)) return
        val hLp = handleParams ?: return
        menuExpanded = true

        val overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val (screenW, screenH) = currentScreenSize()

        // 1) 全屏透明底层拦截层：点击屏幕任意其他地方时立刻收起扇面菜单
        val scrim = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_DOWN) {
                    collapseFanMenu()
                }
                true
            }
        }
        val scrimLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        runCatching { wm.addView(scrim, scrimLp) }
        dismissScrim = scrim

        // 2) 4 枚 2 字带图标的真毛玻璃胶囊气泡，围绕细条以弧度扇形排布
        val prefs = AdSkipApp.instance.repository.prefs
        val actions = listOf(
            FanAction(
                label = if (prefs.adSkipEnabled) "暂停" else "开启",
                iconRes = if (prefs.adSkipEnabled) R.drawable.ic_menu_pause else R.drawable.ic_menu_play,
                highlighted = !prefs.adSkipEnabled,
            ) {
                prefs.adSkipEnabled = !prefs.adSkipEnabled
                collapseFanMenu()
                updateHandleAppearance()
                Toast.makeText(
                    this,
                    if (prefs.adSkipEnabled) "已开启自动跳过" else "已暂停自动跳过",
                    Toast.LENGTH_SHORT,
                ).show()
            },
            FanAction(
                label = "漏判",
                iconRes = R.drawable.ic_menu_bug,
            ) {
                collapseFanMenu()
                val ok = AdSkipAccessibilityService.instance?.captureMissedAdAndOpenReport() == true
                if (!ok) {
                    Toast.makeText(this, "未检测到可抓取的前台应用，正在打开主页", Toast.LENGTH_SHORT).show()
                    openMain()
                }
            },
            FanAction(
                label = "调试",
                iconRes = R.drawable.ic_menu_terminal,
                highlighted = prefs.debugOverlayEnabled,
            ) {
                prefs.debugOverlayEnabled = !prefs.debugOverlayEnabled
                debugView?.visibility = if (prefs.debugOverlayEnabled) View.VISIBLE else View.GONE
                collapseFanMenu()
                Toast.makeText(
                    this,
                    if (prefs.debugOverlayEnabled) "已开启调试浮层" else "已关闭调试浮层",
                    Toast.LENGTH_SHORT,
                ).show()
            },
            FanAction(
                label = "主页",
                iconRes = R.drawable.ic_menu_home,
            ) {
                collapseFanMenu()
                openMain()
            },
        )

        val pillW = dp(92)
        val pillH = dp(42)
        val anchorCenterY = (hLp.y + dp(26)).coerceIn(dp(116), (screenH - dp(116)).coerceAtLeast(dp(116)))

        // 扇形弧度排布：上下两枚略微贴近边缘，中间两枚向外弧形凸出，形成优雅弧面
        val arcOffsets = listOf(
            dp(20) to -dp(81),
            dp(38) to -dp(27),
            dp(38) to dp(27),
            dp(20) to dp(81),
        )

        actions.forEachIndexed { idx, action ->
            val (radialFromEdge, dy) = arcOffsets[idx]
            val pillX = if (dockedRight) {
                (screenW - radialFromEdge - pillW).coerceAtLeast(dp(8))
            } else {
                radialFromEdge.coerceAtMost((screenW - pillW - dp(8)).coerceAtLeast(0))
            }
            val pillY = (anchorCenterY + dy - pillH / 2).coerceIn(dp(28), (screenH - pillH - dp(28)).coerceAtLeast(dp(28)))

            val pillView = buildGlassPillView(action, pillH)
            val pillLp = WindowManager.LayoutParams(
                pillW,
                pillH,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = pillX
                y = pillY
                // Android 12+ 原生硬件背景高斯模糊（真实毛玻璃效果）
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                    blurBehindRadius = dp(18)
                }
            }

            // 弹性弧面展开入场动画
            val startShiftX = if (dockedRight) dp(20).toFloat() else -dp(20).toFloat()
            pillView.alpha = 0f
            pillView.scaleX = 0.72f
            pillView.scaleY = 0.72f
            pillView.translationX = startShiftX

            runCatching { wm.addView(pillView, pillLp) }
            fanPillViews.add(pillView)

            pillView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                .setStartDelay(idx * 24L)
                .setDuration(200L)
                .setInterpolator(OvershootInterpolator(1.15f))
                .start()
        }
    }

    private fun buildGlassPillView(action: FanAction, pillHeightPx: Int): View {
        val radius = pillHeightPx / 2f

        // 底层：半透明磨砂暗玻璃渐变 + 柔和顶光玻璃描边
        val baseGlass = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (action.highlighted) {
                intArrayOf(Color.parseColor("#A8104B3E"), Color.parseColor("#C20C2926"))
            } else {
                intArrayOf(Color.parseColor("#9C2A3444"), Color.parseColor("#B8141A24"))
            },
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setStroke(
                dp(1),
                if (action.highlighted) Color.parseColor("#8834D399") else Color.parseColor("#66FFFFFF"),
            )
        }

        // 顶层：玻璃表面微弱反射高光渐变
        val topSheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#33FFFFFF"), Color.parseColor("#08FFFFFF"), Color.parseColor("#00FFFFFF")),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
        }

        val glassBg = LayerDrawable(arrayOf(baseGlass, topSheen)).apply {
            setLayerInset(1, dp(1), dp(1), dp(1), dp(1))
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = glassBg
            elevation = dp(8).toFloat()
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                }
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS

            val icon = ImageView(context).apply {
                setImageResource(action.iconRes)
                imageTintList = ColorStateList.valueOf(
                    if (action.highlighted) Color.parseColor("#6EE7B7") else Color.parseColor("#E2E8F0"),
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val label = TextView(context).apply {
                text = action.label
                setTextColor(if (action.highlighted) Color.parseColor("#ECFDF5") else Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(7), 0, 0, 0)
            }
            addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(label)

            setOnClickListener { action.onClick() }
        }
    }

    private fun collapseFanMenu() {
        if (!menuExpanded && dismissScrim == null && fanPillViews.isEmpty()) return
        menuExpanded = false
        detachView(dismissScrim)
        dismissScrim = null
        fanPillViews.forEach { detachView(it) }
        fanPillViews.clear()
    }

    private fun updateHandleAppearance() {
        val hit = handleHitArea ?: return
        val bar = handleBar ?: return
        val lp = handleParams ?: return
        val prefs = AdSkipApp.instance.repository.prefs
        val visible = prefs.floatingBallEnabled
        val enabled = prefs.adSkipEnabled

        if (!visible) {
            collapseFanMenu()
            hit.alpha = 0f
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            runCatching { wm.updateViewLayout(hit, lp) }
            return
        }

        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        hit.alpha = (prefs.ballAlpha / 100f).coerceIn(0.15f, 1f)

        bar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(2).toFloat()
            if (enabled) {
                setColor(Color.parseColor("#CCFFFFFF"))
                setStroke(1, Color.parseColor("#44000000"))
            } else {
                setColor(Color.parseColor("#7094A3B8"))
                setStroke(1, Color.parseColor("#33000000"))
            }
        }

        (bar.layoutParams as? FrameLayout.LayoutParams)?.apply {
            gravity = Gravity.CENTER_VERTICAL or if (dockedRight) Gravity.END else Gravity.START
            marginEnd = if (dockedRight) dp(2) else 0
            marginStart = if (dockedRight) 0 else dp(2)
        }

        runCatching { wm.updateViewLayout(hit, lp) }
    }

    private fun bindHandleTouch(hitArea: View, lp: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var lastTapAt = 0L
        val longPressRunnable = Runnable {
            if (!moved) {
                collapseFanMenu()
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
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    v.postDelayed(longPressRunnable, 550L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        v.removeCallbacks(longPressRunnable)
                        if (menuExpanded) collapseFanMenu()
                    }
                    if (moved) {
                        lp.x = startX + dx
                        lp.y = startY + dy
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPressRunnable)
                    if (moved) {
                        val (screenW, _) = currentScreenSize()
                        dockedRight = ev.rawX >= screenW / 2f
                        lp.x = if (dockedRight) (screenW - dp(18)).coerceAtLeast(0) else 0
                        updateHandleAppearance()
                    } else if (ev.action == MotionEvent.ACTION_UP) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapAt < 320L) {
                            lastTapAt = 0L
                            collapseFanMenu()
                            openMain()
                        } else {
                            lastTapAt = now
                            if (menuExpanded) collapseFanMenu() else expandFanMenu()
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun currentScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun openMain() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun detachView(v: View?) {
        if (v != null) runCatching { wm.removeView(v) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "净跃广告跳过常驻服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持无障碍后台稳定，并提供一键反馈未跳过广告入口"
        }
        nm.createNotificationChannel(ch)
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
            .setSmallIcon(R.drawable.ic_notif_skip)
            .setContentTitle(if (prefs.adSkipEnabled) "净跃 AdSkip Pro 运行中" else "净跃 AdSkip Pro 已暂停")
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
        private const val CHANNEL_ID = "ad_skip_pro_fgs"
        private const val NOTIF_ID = 2001
        const val ACTION_CAPTURE_MISSED = "com.adskip.pro.ACTION_CAPTURE_MISSED"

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
