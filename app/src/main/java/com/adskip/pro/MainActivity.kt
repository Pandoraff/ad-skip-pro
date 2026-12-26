package com.adskip.pro

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adskip.pro.data.PrefsManager
import com.adskip.pro.service.FloatingBallService
import com.adskip.pro.service.KeepAliveManager
import com.adskip.pro.ui.AdSkipProTheme
import com.adskip.pro.ui.AppUpdateDialog
import com.adskip.pro.ui.HistoryTab
import com.adskip.pro.ui.HomeTab
import com.adskip.pro.ui.LiquidGlassBottomBar
import com.adskip.pro.ui.LiquidNavItem
import com.adskip.pro.ui.MissedAdReportDialog
import com.adskip.pro.ui.PolicyTab
import com.adskip.pro.ui.RiceMascotIcon
import com.adskip.pro.ui.SettingsTab
import com.adskip.pro.update.AppUpdater
import com.adskip.pro.update.UpdateCheckResult
import com.adskip.pro.update.UpdateInfo

class MainActivity : ComponentActivity() {

    private var refreshTick by mutableIntStateOf(0)
    private var activeTab by mutableIntStateOf(0)
    private var missedReportToShow by mutableStateOf<PendingMissedReport?>(null)
    private var updateToShow by mutableStateOf<UpdateInfo?>(null)
    private var themeMode by mutableStateOf(PrefsManager.THEME_SYSTEM)

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshTick++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        AppUpdater.cleanupOldApks(this)

        val repo = AdSkipApp.instance.repository
        themeMode = repo.prefs.themeMode
        setContent {
            val systemDark = isSystemInDarkTheme()
            val effectiveDark = when (themeMode) {
                PrefsManager.THEME_LIGHT -> false
                PrefsManager.THEME_DARK -> true
                else -> systemDark
            }
            AdSkipProTheme(darkTheme = effectiveDark) {
                LaunchedEffect(Unit) {
                    if (repo.prefs.shouldRunSilentUpdateCheck()) {
                        val baseUrl = repo.prefs.updateApiBaseUrl
                        val res = AppUpdater.checkForUpdate(baseUrl, BuildConfig.VERSION_CODE)
                        repo.prefs.lastUpdateCheckAt = System.currentTimeMillis()
                        if (res is UpdateCheckResult.Available &&
                            res.info.versionCode > repo.prefs.ignoredUpdateVersionCode
                        ) {
                            updateToShow = res.info
                        }
                    }
                }
                val contentLayer = rememberGraphicsLayer()
                val navItems = remember {
                    listOf(
                        LiquidNavItem("首页", Icons.Rounded.Home, Icons.Outlined.Home),
                        LiquidNavItem("策略", Icons.Rounded.Tune, Icons.Outlined.Tune),
                        LiquidNavItem("历史", Icons.Rounded.History, Icons.Outlined.History),
                        LiquidNavItem("设置", Icons.Rounded.Settings, Icons.Outlined.Settings),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface),
                ) {
                    // 底层页面内容录制到 GPU GraphicsLayer，供悬浮液态玻璃底栏 120fps 实时折射
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                contentLayer.record {
                                    this@drawWithContent.drawContent()
                                }
                                drawLayer(contentLayer)
                            },
                    ) {
                        // 极简品牌顶栏：首页展示奶白米粒吉祥物 + 米跳跳
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (activeTab == 0) {
                                RiceMascotIcon(modifier = Modifier.size(34.dp))
                            }
                            Text(
                                text = when (activeTab) {
                                    0 -> "米跳跳"
                                    1 -> "策略"
                                    2 -> "历史"
                                    else -> "设置"
                                },
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                letterSpacing = (-0.5).sp,
                            )
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            when (activeTab) {
                                0 -> HomeTab(
                                    repo = repo,
                                    refreshTick = refreshTick,
                                    onRequestNotificationPerm = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    },
                                )
                                1 -> PolicyTab(repo = repo)
                                2 -> HistoryTab(repo = repo)
                                else -> SettingsTab(
                                    repo = repo,
                                    themeMode = themeMode,
                                    onThemeModeChange = { mode ->
                                        themeMode = mode
                                        repo.prefs.themeMode = mode
                                    },
                                )
                            }
                        }
                    }

                    // 悬浮连续平滑 Apple 液态玻璃底部导航栏
                    LiquidGlassBottomBar(
                        items = navItems,
                        selectedIndex = activeTab,
                        onSelect = { activeTab = it },
                        backdropLayer = contentLayer,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )

                    missedReportToShow?.let { pending ->
                        MissedAdReportDialog(
                            repo = repo,
                            pending = pending,
                            onDismiss = {
                                missedReportToShow = null
                                AdSkipApp.pendingMissedReport = null
                            },
                        )
                    }

                    updateToShow?.let { info ->
                        AppUpdateDialog(
                            info = info,
                            onDismiss = { updateToShow = null },
                            onIgnoreVersion = {
                                repo.prefs.ignoredUpdateVersionCode = info.versionCode
                                updateToShow = null
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshTick++
        // 进入米跳跳主界面自动隐藏侧边悬浮条
        FloatingBallService.setAppForeground(this, true)
        KeepAliveManager.restoreNow(this)
        val repo = AdSkipApp.instance.repository
        repo.flushPendingReportsAsync()
        val prefs = repo.prefs
        if ((prefs.floatingBallEnabled || prefs.debugOverlayEnabled) &&
            (com.adskip.pro.service.AdSkipAccessibilityService.instance != null || Settings.canDrawOverlays(this))
        ) {
            FloatingBallService.ensureRunning(this)
        }
    }

    override fun onPause() {
        super.onPause()
        // 离开米跳跳主界面时自动恢复侧边液态玻璃细条
        FloatingBallService.setAppForeground(this, false)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_MISSED_REPORT, false) == true) {
            AdSkipApp.pendingMissedReport?.let { missedReportToShow = it }
        }
    }

    companion object {
        const val EXTRA_OPEN_MISSED_REPORT = "open_missed_report"
    }
}
