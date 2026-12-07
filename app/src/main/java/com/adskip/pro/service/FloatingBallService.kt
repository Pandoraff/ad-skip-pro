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
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import com.adskip.pro.AdSkipApp
import com.adskip.pro.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 悬浮球 + 调试浮层 + 前台保活服务：
 * - 单击悬浮球：快捷开关「自动跳过」；
 * - 长按悬浮球：一键抓取当前前台「漏识别广告」快照并打开上报页；
 * - 双击悬浮球：打开主界面；
 * - 常驻通知栏提供「反馈当前广告没跳过」快捷操作，隐藏悬浮球也能随时一键上报。
 */
class FloatingBallService : Service() {

    private lateinit var wm: WindowManager
    private var ballView: TextView? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var debugView: TextView? = null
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
        detachView(ballView)
        detachView(debugView)
        ballView = null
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

        if (ballView == null) {
            val sizePx = dp(44)
            val tv = TextView(this).apply {
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            val lp = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(12)
                y = dp(180)
            }
            bindBallTouch(tv, lp)
            runCatching { wm.addView(tv, lp) }
            ballView = tv
            ballParams = lp
        }
        updateBallAppearance()

        if (debugView == null) {
            val dbg = TextView(this).apply {
                setTextColor(Color.parseColor("#E8F5E9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC101820"))
                    cornerRadius = dp(8).toFloat()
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
                x = dp(8)
                y = dp(48)
            }
            runCatching { wm.addView(dbg, lp) }
            debugView = dbg
        } else {
            debugView?.visibility = if (prefs.debugOverlayEnabled) View.VISIBLE else View.GONE
        }
    }

    private fun updateBallAppearance() {
        val tv = ballView ?: return
        val lp = ballParams ?: return
        val prefs = AdSkipApp.instance.repository.prefs
        val visible = prefs.floatingBallEnabled
        val enabled = prefs.adSkipEnabled

        if (!visible) {
            tv.alpha = 0f
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            runCatching { wm.updateViewLayout(tv, lp) }
            return
        }

        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        tv.alpha = prefs.ballAlpha / 100f
        tv.text = if (enabled) "跳" else "停"
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (enabled) Color.parseColor("#E61565C0") else Color.parseColor("#CC616161"))
            setStroke(dp(1), Color.parseColor("#88FFFFFF"))
        }
        runCatching { wm.updateViewLayout(tv, lp) }
    }

    private fun bindBallTouch(view: TextView, lp: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var lastTapAt = 0L
        val longPressRunnable = Runnable {
            if (!moved) {
                val ok = AdSkipAccessibilityService.instance?.captureMissedAdAndOpenReport() == true
                if (!ok) {
                    Toast.makeText(this, "正在打开主界面（未检测到可抓取的前台 App）", Toast.LENGTH_SHORT).show()
                    openMain()
                }
            }
        }

        view.setOnTouchListener { v, ev ->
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
                    if (!moved && ev.action == MotionEvent.ACTION_UP) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapAt < 320L) {
                            lastTapAt = 0L
                            openMain()
                        } else {
                            lastTapAt = now
                            val prefs = AdSkipApp.instance.repository.prefs
                            prefs.adSkipEnabled = !prefs.adSkipEnabled
                            updateBallAppearance()
                            Toast.makeText(
                                this,
                                if (prefs.adSkipEnabled) "自动跳过已开启（长按反馈漏判）" else "自动跳过已暂停",
                                Toast.LENGTH_SHORT,
                            ).show()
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
            .setSmallIcon(android.R.drawable.ic_media_next)
            .setContentTitle(if (prefs.adSkipEnabled) "净跃 AdSkip Pro 运行中" else "净跃 AdSkip Pro 已暂停")
            .setContentText("点此管理黑白名单/历史；遇到漏跳可点下方一键反馈")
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
