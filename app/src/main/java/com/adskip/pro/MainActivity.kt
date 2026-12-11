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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import com.adskip.pro.service.FloatingBallService
import com.adskip.pro.service.KeepAliveManager
import com.adskip.pro.ui.AdSkipProTheme
import com.adskip.pro.ui.HistoryTab
import com.adskip.pro.ui.HomeTab
import com.adskip.pro.ui.LiquidGlassBottomBar
import com.adskip.pro.ui.LiquidNavItem
import com.adskip.pro.ui.MissedAdReportDialog
import com.adskip.pro.ui.PolicyTab
import com.adskip.pro.ui.SettingsTab

class MainActivity : ComponentActivity() {

    private var refreshTick by mutableIntStateOf(0)
    private var activeTab by mutableIntStateOf(0)
    private var missedReportToShow by mutableStateOf<PendingMissedReport?>(null)

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshTick++
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        val repo = AdSkipApp.instance.repository
        setContent {
            AdSkipProTheme {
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
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                titleContentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            title = {
                                Text(
                                    text = when (activeTab) {
                                        0 -> "净跃"
                                        1 -> "策略"
                                        2 -> "历史"
                                        else -> "设置"
                                    },
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            },
                        )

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
                                else -> SettingsTab(repo = repo)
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
        // 进入净跃主界面自动隐藏侧边悬浮条
        FloatingBallService.setAppForeground(this, true)
        KeepAliveManager.restoreNow(this)
        val repo = AdSkipApp.instance.repository
        repo.flushPendingReportsAsync()
        val prefs = repo.prefs
        if (Settings.canDrawOverlays(this) && (prefs.floatingBallEnabled || prefs.debugOverlayEnabled)) {
            FloatingBallService.startOrUpdate(this)
        }
    }

    override fun onPause() {
        super.onPause()
        // 离开净跃主界面时自动恢复侧边液态玻璃细条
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
