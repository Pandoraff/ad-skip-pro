package com.adskip.pro.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.data.AppRepository
import com.adskip.pro.service.FloatingBallService
import com.adskip.pro.service.KeepAliveManager
import kotlin.math.roundToInt

@Composable
fun HomeTab(
    repo: AppRepository,
    refreshTick: Int,
    onRequestNotificationPerm: () -> Unit,
) {
    val context = LocalContext.current
    val policies by repo.policies.collectAsState()
    val history by repo.history.collectAsState()
    val suppressions by repo.suppressions.collectAsState()

    val a11yOk = remember(refreshTick) { KeepAliveManager.isAccessibilityEnabled(context) }
    val overlayOk = remember(refreshTick) { Settings.canDrawOverlays(context) }
    val notifOk = remember(refreshTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val secureOk = remember(refreshTick) { KeepAliveManager.hasWriteSecureSettings(context) }

    var skipEnabled by remember { mutableStateOf(repo.prefs.adSkipEnabled) }
    var ballEnabled by remember { mutableStateOf(repo.prefs.floatingBallEnabled) }
    var ballAlpha by remember { mutableIntStateOf(repo.prefs.ballAlpha) }
    var debugEnabled by remember { mutableStateOf(repo.prefs.debugOverlayEnabled) }

    val dedicatedCount = policies.count { it.mode == AppPolicyMode.DEDICATED }
    val bypassCount = policies.count { it.mode == AppPolicyMode.BYPASS }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 状态总览卡片
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (a11yOk && skipEnabled) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (a11yOk && skipEnabled) "净跃 AdSkip Pro 守护中" else "服务未就绪或已暂停",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "7天已跳过 ${history.size} 次 · 专项黑名单 $dedicatedCount 个 · 免检白名单 $bypassCount 个 · 已放行误判 ${suppressions.size} 条",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        // 权限检查卡片
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("权限与防杀自愈", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                PermRow(
                    title = "无障碍服务（必需）",
                    ok = a11yOk,
                    actionLabel = if (a11yOk) "已开启" else "去开启",
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                )
                PermRow(
                    title = "悬浮窗权限（悬浮球 & 调试浮层）",
                    ok = overlayOk,
                    actionLabel = if (overlayOk) "已允许" else "去授权",
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                        )
                    },
                )
                PermRow(
                    title = "通知权限（常驻保活 & 快捷反馈）",
                    ok = notifOk,
                    actionLabel = if (notifOk) "已允许" else "去授权",
                    onClick = onRequestNotificationPerm,
                )
                PermRow(
                    title = "无障碍防杀自愈（免 Root ADB 授权）",
                    ok = secureOk,
                    actionLabel = if (secureOk) "已激活" else "复制命令",
                    onClick = {
                        val cmd = "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
                        copyToClipboard(context, "adb_grant", cmd)
                        Toast.makeText(context, "已复制 ADB 授权命令，连电脑执行一次即可永久激活自愈", Toast.LENGTH_LONG).show()
                    },
                )
            }
        }

        // 快捷控制卡片
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("运行控制", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                SwitchRow(
                    title = "自动跳过广告总开关",
                    subtitle = "关闭后停止所有点击与上滑动作",
                    checked = skipEnabled,
                    onCheckedChange = { on ->
                        skipEnabled = on
                        repo.prefs.adSkipEnabled = on
                        if (on) {
                            KeepAliveManager.scheduleWatch(context)
                            if (overlayOk && (ballEnabled || debugEnabled)) FloatingBallService.startOrUpdate(context)
                        } else {
                            KeepAliveManager.cancelWatch(context)
                            if (!ballEnabled && !debugEnabled) FloatingBallService.stop(context)
                            else if (overlayOk) FloatingBallService.startOrUpdate(context)
                        }
                    },
                )

                SwitchRow(
                    title = "显示悬浮球",
                    subtitle = "单击开关跳过 · 长按一键抓取漏判广告 · 双击回主页",
                    checked = ballEnabled,
                    onCheckedChange = { on ->
                        ballEnabled = on
                        repo.prefs.floatingBallEnabled = on
                        if (overlayOk) {
                            if (on || skipEnabled || debugEnabled) FloatingBallService.startOrUpdate(context)
                            else FloatingBallService.stop(context)
                        }
                    },
                )

                if (ballEnabled) {
                    Column {
                        Text("悬浮球透明度: $ballAlpha%", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = ballAlpha.toFloat(),
                            onValueChange = { v ->
                                val step = (v / 5f).roundToInt() * 5
                                ballAlpha = step.coerceIn(10, 100)
                                repo.prefs.ballAlpha = ballAlpha
                                if (overlayOk) FloatingBallService.startOrUpdate(context)
                            },
                            valueRange = 10f..100f,
                        )
                    }
                }

                SwitchRow(
                    title = "实时调试浮层",
                    subtitle = "屏幕右上角显示路由模式、节点数与命中结论（不干扰无障碍判定）",
                    checked = debugEnabled,
                    onCheckedChange = { on ->
                        debugEnabled = on
                        repo.prefs.debugOverlayEnabled = on
                        if (overlayOk) FloatingBallService.startOrUpdate(context)
                    },
                )
            }
        }

        // 快速说明卡片
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("已内置红果双端开箱适配", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "• 红果免费短剧 (com.phoenix.read) 与 红果免费漫剧 (com.kylin.read) 已自动设为「专项黑名单」，挂载 M5 短剧引擎 + M6 视觉兜底，零无关扫描。\n" +
                        "• 其余普通 App 自动走轻量通用开屏/弹窗/摇一摇规则。\n" +
                        "• 遇到误点请在「历史」页一键放行；遇到漏跳可长按悬浮球或下拉通知栏一键上报。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PermRow(title: String, ok: Boolean, actionLabel: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (ok) "状态正常" else "未配置",
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        if (ok) {
            OutlinedButton(onClick = onClick) { Text(actionLabel) }
        } else {
            Button(onClick = onClick) { Text(actionLabel) }
        }
    }
}

@Composable
fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
