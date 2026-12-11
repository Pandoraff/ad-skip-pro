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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.adskip.pro.service.FloatingBallService
import com.adskip.pro.service.KeepAliveManager
import com.adskip.pro.ui.AdSkipProTheme
import com.adskip.pro.ui.HistoryTab
import com.adskip.pro.ui.HomeTab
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
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.surface,
                    topBar = {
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
                    },
                    bottomBar = {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            NavigationBarItem(
                                selected = activeTab == 0,
                                onClick = { activeTab = 0 },
                                icon = {
                                    Icon(
                                        if (activeTab == 0) Icons.Rounded.Home else Icons.Outlined.Home,
                                        contentDescription = "首页",
                                    )
                                },
                                label = { Text("首页") },
                            )
                            NavigationBarItem(
                                selected = activeTab == 1,
                                onClick = { activeTab = 1 },
                                icon = {
                                    Icon(
                                        if (activeTab == 1) Icons.Rounded.Tune else Icons.Outlined.Tune,
                                        contentDescription = "策略",
                                    )
                                },
                                label = { Text("策略") },
                            )
                            NavigationBarItem(
                                selected = activeTab == 2,
                                onClick = { activeTab = 2 },
                                icon = {
                                    Icon(
                                        if (activeTab == 2) Icons.Rounded.History else Icons.Outlined.History,
                                        contentDescription = "历史",
                                    )
                                },
                                label = { Text("历史") },
                            )
                            NavigationBarItem(
                                selected = activeTab == 3,
                                onClick = { activeTab = 3 },
                                icon = {
                                    Icon(
                                        if (activeTab == 3) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                        contentDescription = "设置",
                                    )
                                },
                                label = { Text("设置") },
                            )
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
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
        KeepAliveManager.restoreNow(this)
        val repo = AdSkipApp.instance.repository
        repo.flushPendingReportsAsync()
        val prefs = repo.prefs
        if (Settings.canDrawOverlays(this) && (prefs.floatingBallEnabled || prefs.debugOverlayEnabled)) {
            FloatingBallService.startOrUpdate(this)
        }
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
