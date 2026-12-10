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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.adskip.pro.AdSkipApp
import com.adskip.pro.MainActivity
import com.adskip.pro.R
import com.adskip.pro.data.PrefsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 深曜石毛玻璃悬浮按钮 + 展开微菜单 + 调试浮层 + 前台保活服务：
 * - 支持「极简圆球 (Orb)」与「磨砂胶囊 (Pill)」两种视觉形态；
 * - 单击：展开/收起毛玻璃快捷微菜单（暂停/开启、抓漏判、打开主页）；
 * - 长按：一键抓取当前前台「漏识别广告」脱敏快照并拉起上报；
 * - 双击：快速返回主界面；
 * - 拖动：自由定位，抬手自动轻量避让边缘。
 */
class FloatingBallService : Service() {

    private lateinit var wm: WindowManager
    private var rootContainer: LinearLayout? = null
    private var ballContainer: FrameLayout? = null
    private var ballIcon: ImageView? = null
    private var ballLabel: TextView? = null
    private var statusDot: View? = null
    private var menuContainer: LinearLayout? = null
    private var toggleMenuBtn: TextView? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var debugView: TextView? = null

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
        ballContainer = null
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
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.START
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }

            // 1) 主悬浮按钮容器（曜石毛玻璃圆球 / 胶囊）
            val ballFrame = FrameLayout(this).apply {
                elevation = dp(8).toFloat()
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }

            val innerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }

            val icon = ImageView(this).apply {
                setImageResource(R.drawable.ic_notif_skip)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val label = TextView(this).apply {
                setTextColor(Color.parseColor("#ECFDF5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(5), 0, dp(2), 0)
            }
            innerRow.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)))
            innerRow.addView(label)

            ballFrame.addView(
                innerRow,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )

            val dot = View(this)
            ballFrame.addView(
                dot,
                FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(4)
                    marginEnd = dp(4)
                },
            )

            // 2) 点击展开的毛玻璃快捷微菜单
            val menu = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(dp(6), dp(6), dp(6), dp(6))
                elevation = dp(10).toFloat()
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.parseColor("#EB0F172A"))
                    setStroke(dp(1), Color.parseColor("#6610B981"))
                }
            }

            val toggleBtn = createMenuChip("暂停跳过") {
                val p = AdSkipApp.instance.repository.prefs
                p.adSkipEnabled = !p.adSkipEnabled
                setMenuExpanded(false)
                updateBallAppearance()
                Toast.makeText(
                    this,
                    if (p.adSkipEnabled) "净跃防护已开启" else "净跃防护已暂停",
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

            root.addView(ballFrame)
            root.addView(
                menu,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) },
            )

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(14)
                y = dp(200)
            }

            bindBallTouch(ballFrame, root, lp)
            runCatching { wm.addView(root, lp) }
            rootContainer = root
            ballContainer = ballFrame
            ballIcon = icon
            ballLabel = label
            statusDot = dot
            menuContainer = menu
            toggleMenuBtn = toggleBtn
            ballParams = lp
        }
        updateBallAppearance()

        if (debugView == null) {
            val dbg = TextView(this).apply {
                setTextColor(Color.parseColor("#D1FAE5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.MONOSPACE
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E00B1320"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor("#5510B981"))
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
        setTextColor(Color.parseColor("#F1F5F9"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { onClick() }
    }

    private fun createMenuDivider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#2694A3B8"))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        }
    }

    private fun setMenuExpanded(expanded: Boolean) {
        menuExpanded = expanded
        menuContainer?.visibility = if (expanded) View.VISIBLE else View.GONE
        mainHandler.removeCallbacks(autoCollapseRunnable)
        if (expanded) {
            mainHandler.postDelayed(autoCollapseRunnable, 4_500L)
        }
        val root = rootContainer ?: return
        val lp = ballParams ?: return
        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun updateBallAppearance() {
        val root = rootContainer ?: return
        val ball = ballContainer ?: return
        val icon = ballIcon ?: return
        val label = ballLabel ?: return
        val dot = statusDot ?: return
        val lp = ballParams ?: return
        val prefs = AdSkipApp.instance.repository.prefs
        val visible = prefs.floatingBallEnabled
        val enabled = prefs.adSkipEnabled
        val isPill = prefs.ballStyle == PrefsManager.BALL_STYLE_PILL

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
        root.alpha = prefs.ballAlpha / 100f

        val strokeColor = if (enabled) Color.parseColor("#CC10B981") else Color.parseColor("#8864748B")
        val fillColor = if (enabled) Color.parseColor("#E00F172A") else Color.parseColor("#CC1E293B")
        val iconTint = if (enabled) Color.parseColor("#34D399") else Color.parseColor("#94A3B8")
        val dotColor = if (enabled) Color.parseColor("#10B981") else Color.parseColor("#94A3B8")

        icon.imageTintList = ColorStateList.valueOf(iconTint)
        toggleMenuBtn?.text = if (enabled) "暂停跳过" else "开启跳过"

        if (isPill) {
            label.visibility = View.VISIBLE
            label.text = if (enabled) "净跃中" else "已暂停"
            label.setTextColor(if (enabled) Color.parseColor("#ECFDF5") else Color.parseColor("#CBD5E1"))
            ball.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(38),
            )
            ball.setPadding(dp(12), 0, dp(14), 0)
            ball.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(19).toFloat()
                setColor(fillColor)
                setStroke(dp(1), strokeColor)
            }
            (dot.layoutParams as? FrameLayout.LayoutParams)?.apply {
                topMargin = dp(5)
                marginEnd = dp(6)
            }
        } else {
            label.visibility = View.GONE
            val sizePx = dp(46)
            ball.layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            ball.setPadding(0, 0, 0, 0)
            ball.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fillColor)
                setStroke((1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(2), strokeColor)
            }
            (dot.layoutParams as? FrameLayout.LayoutParams)?.apply {
                topMargin = dp(5)
                marginEnd = dp(5)
            }
        }

        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
            setStroke(dp(1), Color.parseColor("#E00F172A"))
        }

        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun bindBallTouch(ballView: View, rootView: View, lp: WindowManager.LayoutParams) {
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

        ballView.setOnTouchListener { v, ev ->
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
                    if (!moved && ev.action == MotionEvent.ACTION_UP) {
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
            .setColor(Color.parseColor("#059669"))
            .setContentTitle(if (prefs.adSkipEnabled) "净跃 AdSkip Pro 运行中" else "净跃 AdSkip Pro 已暂停")
            .setContentText("点此管理策略/历史；遇到漏跳可点下方一键反馈")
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
