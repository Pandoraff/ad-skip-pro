package com.adskip.pro.service

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.adskip.pro.AdSkipApp

/**
 * 免 Root 无障碍防杀自愈保活管理器（吸收并优化自本地 D:\project\ad_skip）：
 * - 通过一次 `adb shell pm grant com.adskip.pro android.permission.WRITE_SECURE_SETTINGS` 获得写安全设置权限；
 * - 当国产 ROM（OriginOS / HyperOS）后台静默关闭无障碍时，在 onUnbind/onDestroy 及低频守卫中自动恢复；
 * - 将原 3 秒高频轮询优化为 60 秒低频守卫 + 卸载回调即时拉起，显著降低耗电。
 */
object KeepAliveManager {
    private const val WATCH_INTERVAL_MS = 60_000L
    private const val REQUEST_CODE = 1007
    private var restoreToken = 0

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun serviceComponent(context: Context): String =
        ComponentName(context, AdSkipAccessibilityService::class.java).flattenToString()

    fun isAccessibilityEnabled(context: Context): Boolean {
        val resolver = context.contentResolver
        val master = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        if (master != 1) return false
        val setting = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return isListed(setting, context)
    }

    private fun isListed(current: String, context: Context): Boolean {
        val full = serviceComponent(context)
        val short = "${context.packageName}/.service.AdSkipAccessibilityService"
        return current.split(':').any { it == full || it == short }
    }

    /** 尝试把本应用的无障碍服务写回系统安全设置（保留用户已开启的其他无障碍服务） */
    fun restoreNow(context: Context): Boolean {
        if (!hasWriteSecureSettings(context)) return false
        val prefs = AdSkipApp.instance.repository.prefs
        if (!prefs.keepAliveEnabled || !prefs.adSkipEnabled) return false

        val resolver = context.contentResolver
        return try {
            val current = Settings.Secure.getString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            if (!isListed(current, context)) {
                val component = serviceComponent(context)
                val merged = if (current.isBlank()) component else "$current:$component"
                Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged)
            }
            if (Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
                Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun restoreSoon(context: Context) {
        val prefs = AdSkipApp.instance.repository.prefs
        if (!prefs.keepAliveEnabled || !prefs.adSkipEnabled || !hasWriteSecureSettings(context)) return
        val token = ++restoreToken
        restoreNow(context)
        scheduleWatch(context)
        val handler = Handler(Looper.getMainLooper())
        longArrayOf(500L, 1_500L, 3_000L).forEach { delay ->
            handler.postDelayed({
                if (token == restoreToken) restoreNow(context)
            }, delay)
        }
    }

    fun scheduleWatch(context: Context) {
        val prefs = AdSkipApp.instance.repository.prefs
        if (!prefs.keepAliveEnabled || !prefs.adSkipEnabled || !hasWriteSecureSettings(context)) return
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = watchPendingIntent(context)
        val triggerAt = SystemClock.elapsedRealtime() + WATCH_INTERVAL_MS
        alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
    }

    fun cancelWatch(context: Context) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.cancel(watchPendingIntent(context))
    }

    private fun watchPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, RestoreReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class RestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = AdSkipApp.instance.repository.prefs
        if (!prefs.keepAliveEnabled || !prefs.adSkipEnabled) return
        KeepAliveManager.restoreNow(context)
        KeepAliveManager.scheduleWatch(context)
    }
}
