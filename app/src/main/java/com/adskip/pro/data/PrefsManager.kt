package com.adskip.pro.data

import android.content.Context
import android.content.SharedPreferences
import com.adskip.pro.BuildConfig
import com.adskip.pro.core.policy.RulePresets

class PrefsManager(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var adSkipEnabled: Boolean
        get() = prefs.getBoolean(KEY_AD_SKIP_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_AD_SKIP_ENABLED, value).apply()

    var floatingBallEnabled: Boolean
        get() = prefs.getBoolean(KEY_BALL_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_BALL_ENABLED, value).apply()

    var ballAlpha: Int
        get() = prefs.getInt(KEY_BALL_ALPHA, 88).coerceIn(15, 100)
        set(value) = prefs.edit().putInt(KEY_BALL_ALPHA, value.coerceIn(15, 100)).apply()

    /** 悬浮球形态：orb（极简圆球）/ pill（磨砂胶囊） */
    var ballStyle: String
        get() = prefs.getString(KEY_BALL_STYLE, BALL_STYLE_ORB) ?: BALL_STYLE_ORB
        set(value) = prefs.edit().putString(KEY_BALL_STYLE, value).apply()

    var debugOverlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_DEBUG_OVERLAY, false)
        set(value) = prefs.edit().putBoolean(KEY_DEBUG_OVERLAY, value).apply()

    var genericModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_GENERIC_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_GENERIC_ENABLED, value).apply()

    var genericModuleIds: List<String>
        get() {
            val raw = prefs.getString(KEY_GENERIC_MODULES, null)
                ?: return RulePresets.DEFAULT_GENERIC_MODULE_IDS
            return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        set(value) = prefs.edit().putString(KEY_GENERIC_MODULES, value.distinct().joinToString(",")).apply()

    var globalCustomKeywords: String
        get() = prefs.getString(KEY_CUSTOM_KEYWORDS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CUSTOM_KEYWORDS, value).apply()

    fun globalCustomKeywordList(): List<String> =
        globalCustomKeywords.split(',', '，', '、', ';', '；').map { it.trim() }.filter { it.isNotEmpty() }

    var keepAliveEnabled: Boolean
        get() = prefs.getBoolean(KEY_KEEP_ALIVE, true)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_ALIVE, value).apply()

    /** 外观主题模式：system（跟随系统）/ light（浅色）/ dark（深色） */
    var themeMode: String
        get() = prefs.getString(KEY_THEME_MODE, THEME_SYSTEM) ?: THEME_SYSTEM
        set(value) = prefs.edit().putString(KEY_THEME_MODE, value).apply()

    /**
     * 识别命中但操作失败 / 连续多次重试未生效时，自动无感上报脱敏诊断（同类每日限 1 次）。
     * 仅在已内置或配置了有效网关地址时实际生效。
     */
    var autoReportActionFailure: Boolean
        get() = prefs.getBoolean(KEY_AUTO_REPORT_FAIL, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_REPORT_FAIL, value).apply()

    /** 开发者覆写的自定义网关 URL（普通用户无需填写，默认直接走编译期内置网关） */
    var customReportGatewayUrl: String
        get() = prefs.getString(KEY_REPORT_GATEWAY_URL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_REPORT_GATEWAY_URL, value.trim()).apply()

    var customReportGatewayKey: String
        get() = prefs.getString(KEY_REPORT_GATEWAY_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_REPORT_GATEWAY_KEY, value.trim()).apply()

    /** 最终生效的网关地址：优先开发者覆写，否则无缝使用 APK 编译期内置地址（用户零感知） */
    val effectiveReportGatewayUrl: String
        get() = customReportGatewayUrl.ifBlank { BuildConfig.DEFAULT_REPORT_GATEWAY_URL }

    val effectiveReportGatewayKey: String
        get() = customReportGatewayKey.ifBlank { BuildConfig.DEFAULT_REPORT_GATEWAY_KEY }

    val hasBuiltInGateway: Boolean
        get() = BuildConfig.DEFAULT_REPORT_GATEWAY_URL.isNotBlank()

    val isReportGatewayReady: Boolean
        get() = effectiveReportGatewayUrl.isNotBlank()

    /** 软件内更新接口根地址（复用网关域名，提取 scheme://host[:port]） */
    val updateApiBaseUrl: String
        get() {
            val raw = effectiveReportGatewayUrl.trim()
            if (raw.isEmpty()) return ""
            return runCatching {
                val u = java.net.URL(raw)
                val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                "${u.protocol}://${u.host}$portPart"
            }.getOrDefault("")
        }

    var lastUpdateCheckAt: Long
        get() = prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_UPDATE_CHECK, value).apply()

    var ignoredUpdateVersionCode: Int
        get() = prefs.getInt(KEY_IGNORED_UPDATE_VER, 0)
        set(value) = prefs.edit().putInt(KEY_IGNORED_UPDATE_VER, value).apply()

    fun shouldRunSilentUpdateCheck(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (updateApiBaseUrl.isBlank()) return false
        return nowMs - lastUpdateCheckAt >= 24L * 60L * 60L * 1000L
    }

    /** 记录某类自动上报上次触发时间戳，防止同一规则重复刷屏（24 小时去重） */
    fun shouldAutoReport(dedupKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = prefs.getLong("auto_rep_$dedupKey", 0L)
        if (nowMs - last < 24L * 60L * 60L * 1000L) return false
        prefs.edit().putLong("auto_rep_$dedupKey", nowMs).apply()
        return true
    }

    var seedInitialized: Boolean
        get() = prefs.getBoolean(KEY_SEED_INIT, false)
        set(value) = prefs.edit().putBoolean(KEY_SEED_INIT, value).apply()

    companion object {
        private const val PREFS_NAME = "ad_skip_pro_prefs"
        private const val KEY_AD_SKIP_ENABLED = "ad_skip_enabled"
        private const val KEY_BALL_ENABLED = "ball_enabled"
        private const val KEY_BALL_ALPHA = "ball_alpha"
        private const val KEY_BALL_STYLE = "ball_style"
        const val BALL_STYLE_ORB = "orb"
        const val BALL_STYLE_PILL = "pill"
        private const val KEY_DEBUG_OVERLAY = "debug_overlay"
        private const val KEY_GENERIC_ENABLED = "generic_enabled"
        private const val KEY_GENERIC_MODULES = "generic_modules"
        private const val KEY_CUSTOM_KEYWORDS = "custom_keywords"
        private const val KEY_KEEP_ALIVE = "keep_alive"
        private const val KEY_THEME_MODE = "theme_mode"
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        private const val KEY_AUTO_REPORT_FAIL = "auto_report_action_failure"
        private const val KEY_REPORT_GATEWAY_URL = "report_gateway_url"
        private const val KEY_REPORT_GATEWAY_KEY = "report_gateway_key"
        private const val KEY_LAST_UPDATE_CHECK = "last_update_check_at"
        private const val KEY_IGNORED_UPDATE_VER = "ignored_update_version_code"
        private const val KEY_SEED_INIT = "seed_initialized_v1"
    }
}
