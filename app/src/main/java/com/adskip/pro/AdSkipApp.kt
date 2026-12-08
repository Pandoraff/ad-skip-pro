package com.adskip.pro

import android.app.Application
import com.adskip.pro.core.model.UiSnapshot
import com.adskip.pro.data.AppRepository

/**
 * 暂存悬浮球/通知栏一键抓取到的「漏识别广告」快照，跳转到主界面后立刻弹出脱敏预览上报对话框。
 */
data class PendingMissedReport(
    val snapshot: UiSnapshot,
    val appName: String,
    val targetAppVersion: String,
    val routeSummary: String,
    val capturedAt: Long,
    val diagnosticExtra: String = "",
)

class AdSkipApp : Application() {
    lateinit var repository: AppRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = AppRepository(this)
    }

    companion object {
        @Volatile
        lateinit var instance: AdSkipApp
            private set

        @Volatile
        var pendingMissedReport: PendingMissedReport? = null
    }
}
