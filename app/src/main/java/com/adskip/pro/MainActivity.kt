package com.adskip.pro

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adskip.pro.service.FloatingBallService
import com.adskip.pro.service.KeepAliveManager
import com.adskip.pro.ui.AdSkipColors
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
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        val repo = AdSkipApp.instance.repository
        setContent {
            AdSkipProTheme {
                Scaffold(
                    containerColor = AdSkipColors.Canvas,
                    topBar = {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = AdSkipColors.Canvas,
                                titleContentColor = AdSkipColors.SlateTitle,
                            ),
                            title = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(AdSkipColors.EmeraldBright),
                                    )
                                    Column {
                                        Text(
                                            text = when (activeTab) {
                                                0 -> "净跃 AdSkip Pro"
                                                1 -> "策略与名单"
                                                2 -> "历史与补正"
                                                else -> "系统设置"
                                            },
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            },
                        )
                    },
                    bottomBar = {
                        Column {
                            HorizontalDivider(color = AdSkipColors.CardBorder, thickness = 1.dp)
                            NavigationBar(
                                containerColor = Color.White,
                                tonalElevation = 0.dp,
                            ) {
                                val navColors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AdSkipColors.Emerald,
                                    selectedTextColor = AdSkipColors.Emerald,
                                    indicatorColor = AdSkipColors.MintSoft,
                                    unselectedIconColor = AdSkipColors.SlateMuted,
                                    unselectedTextColor = AdSkipColors.SlateMuted,
                                )
                                NavigationBarItem(
                                    selected = activeTab == 0,
                                    onClick = { activeTab = 0 },
                                    icon = { Icon(Icons.Rounded.Home, contentDescription = "首页") },
                                    label = { Text("首页", fontWeight = if (activeTab == 0) FontWeight.SemiBold else FontWeight.Normal) },
                                    colors = navColors,
                                )
                                NavigationBarItem(
                                    selected = activeTab == 1,
                                    onClick = { activeTab = 1 },
                                    icon = { Icon(Icons.Rounded.Tune, contentDescription = "策略") },
                                    label = { Text("策略", fontWeight = if (activeTab == 1) FontWeight.SemiBold else FontWeight.Normal) },
                                    colors = navColors,
                                )
                                NavigationBarItem(
                                    selected = activeTab == 2,
                                    onClick = { activeTab = 2 },
                                    icon = { Icon(Icons.Rounded.History, contentDescription = "历史") },
                                    label = { Text("历史", fontWeight = if (activeTab == 2) FontWeight.SemiBold else FontWeight.Normal) },
                                    colors = navColors,
                                )
                                NavigationBarItem(
                                    selected = activeTab == 3,
                                    onClick = { activeTab = 3 },
                                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "设置") },
                                    label = { Text("设置", fontWeight = if (activeTab == 3) FontWeight.SemiBold else FontWeight.Normal) },
                                    colors = navColors,
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AdSkipColors.Canvas)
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
