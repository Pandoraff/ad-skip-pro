package com.adskip.pro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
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
 * 侧边隐形细条（Edge Handle）+ 极简快捷菜单 + 调试浮层 + 前台保活服务：
 * - 平时自动吸附屏幕左/右边缘，仅露出 4dp×38dp 半透明胶囊细条，不遮挡画面；
 * - 单击细条：展开/收起极简快捷菜单（暂停/开启、抓取漏判、打开主页）；
 * - 长按细条：一键抓取当前前台「漏识别广告」脱敏快照并拉起上报；
 * - 双击细条：快速返回主界面；
 * - 拖动抬手：自动吸附到最近的左侧或右侧屏幕边缘。
 */
class FloatingBallService : Service() {

    private lateinit var wm: WindowManager
    private var rootContainer: LinearLayout? = null
    private var handleHitArea: FrameLayout? = null
    private var handleBar: View? = null
    private var menuContainer: LinearLayout? = null
    private var toggleMenuBtn: TextView? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var debugView: TextView? = null

    private var dockedRight = true
    private var menuExpanded = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoCollapseRunnable = Runnable { setMenuExpanded(false) }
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
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        detachView(rootContainer)
        detachView(debugView)
        rootContainer = null
        handleHitArea = null
        handleBar = null
        menuContainer = null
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

        if (rootContainer == null) {
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }

            // 1) 极简快捷微菜单（点击细条展开，默认隐藏）
            val menu = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(dp(4), dp(4), dp(4), dp(4))
                elevation = dp(8).toFloat()
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.parseColor("#EB18181B"))
                }
            }

            val toggleBtn = createMenuChip("暂停跳过") {
                val p = AdSkipApp.instance.repository.prefs
                p.adSkipEnabled = !p.adSkipEnabled
                setMenuExpanded(false)
                updateHandleAppearance()
                Toast.makeText(
                    this,
                    if (p.adSkipEnabled) "已开启自动跳过" else "已暂停自动跳过",
                    Toast.LENGTH_SHORT,
                ).show()
            }
            val missedBtn = createMenuChip("抓取漏判") {
                setMenuExpanded(false)
                val ok = AdSkipAccessibilityService.instance?.captureMissedAdAndOpenReport() == true
                if (!ok) {
                    Toast.makeText(this, "未检测到可抓取的前台应用，正在打开主页", Toast.LENGTH_SHORT).show()
                    openMain()
                }
            }
            val homeBtn = createMenuChip("打开主页") {
                setMenuExpanded(false)
                openMain()
            }

            menu.addView(toggleBtn)
            menu.addView(createMenuDivider())
            menu.addView(missedBtn)
            menu.addView(createMenuDivider())
            menu.addView(homeBtn)

            // 2) 侧边隐形细条（18dp×52dp 透明触控热区，内含 4dp×38dp 胶囊细条）
            val hitArea = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(52))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            val bar = View(this)
            hitArea.addView(
                bar,
                FrameLayout.LayoutParams(dp(4), dp(38), Gravity.CENTER_VERTICAL or Gravity.END).apply {
                    marginEnd = dp(2)
                },
            )

            root.addView(
                menu,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(6) },
            )
            root.addView(hitArea)

            val screenW = resources.displayMetrics.widthPixels
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (screenW - dp(18)).coerceAtLeast(0)
                y = dp(260)
            }

            bindHandleTouch(hitArea, root, lp)
            runCatching { wm.addView(root, lp) }
            rootContainer = root
            handleHitArea = hitArea
            handleBar = bar
            menuContainer = menu
            toggleMenuBtn = toggleBtn
            ballParams = lp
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

    private fun createMenuChip(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#F4F4F5"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(9), dp(14), dp(9))
        setOnClickListener { onClick() }
    }

    private fun createMenuDivider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#1FFFFFFF"))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(10)
            marginEnd = dp(10)
        }
    }

    private fun setMenuExpanded(expanded: Boolean) {
        menuExpanded = expanded
        val root = rootContainer ?: return
        val menu = menuContainer ?: return
        val hit = handleHitArea ?: return
        val lp = ballParams ?: return

        // 根据吸附在左侧还是右侧，动态调整菜单与细条的左右顺序，防止菜单超出屏幕
        root.removeAllViews()
        if (dockedRight) {
            root.addView(
                menu,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(6) },
            )
            root.addView(hit)
        } else {
            root.addView(hit)
            root.addView(
                menu,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(6) },
            )
        }

        menu.visibility = if (expanded) View.VISIBLE else View.GONE
        mainHandler.removeCallbacks(autoCollapseRunnable)
        if (expanded) {
            mainHandler.postDelayed(autoCollapseRunnable, 4_000L)
        }

        val screenW = resources.displayMetrics.widthPixels
        if (dockedRight) {
            // 展开时往左让出菜单宽度，收起时贴紧右边缘
            val estWidth = if (expanded) dp(122) else dp(18)
            lp.x = (screenW - estWidth).coerceAtLeast(0)
        } else {
            lp.x = 0
        }
        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun updateHandleAppearance() {
        val root = rootContainer ?: return
        val bar = handleBar ?: return
        val lp = ballParams ?: return
        val prefs = AdSkipApp.instance.repository.prefs
        val visible = prefs.floatingBallEnabled
        val enabled = prefs.adSkipEnabled

        if (!visible) {
            // 保留透明不拦截触摸的保活窗口，防止国产 ROM 迅速挂起后台服务
            root.alpha = 0f
            setMenuExpanded(false)
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            runCatching { wm.updateViewLayout(root, lp) }
            return
        }

        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        root.alpha = (prefs.ballAlpha / 100f).coerceIn(0.15f, 1f)
        toggleMenuBtn?.text = if (enabled) "暂停跳过" else "开启跳过"

        // 极简半透明中性细条：开启时柔白带极细暗边（深浅背景都清晰但不抢眼），暂停时淡灰
        bar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(2).toFloat()
            if (enabled) {
                setColor(Color.parseColor("#C8FFFFFF"))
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

        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun bindHandleTouch(hitArea: View, rootView: View, lp: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var lastTapAt = 0L
        val longPressRunnable = Runnable {
            if (!moved) {
                setMenuExpanded(false)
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
                        if (menuExpanded) setMenuExpanded(false)
                    }
                    if (moved) {
                        lp.x = startX + dx
                        lp.y = startY + dy
                        runCatching { wm.updateViewLayout(rootView, lp) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPressRunnable)
                    if (moved) {
                        // 抬手自动吸附到最近的左/右屏幕边缘
                        val screenW = resources.displayMetrics.widthPixels
                        dockedRight = ev.rawX >= screenW / 2f
                        lp.x = if (dockedRight) (screenW - dp(18)).coerceAtLeast(0) else 0
                        updateHandleAppearance()
                    } else if (ev.action == MotionEvent.ACTION_UP) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapAt < 320L) {
                            lastTapAt = 0L
                            setMenuExpanded(false)
                            openMain()
                        } else {
                            lastTapAt = now
                            setMenuExpanded(!menuExpanded)
                        }
                    }
                    true
                }

                else -> false
            }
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
