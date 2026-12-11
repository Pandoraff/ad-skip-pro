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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import java.util.Calendar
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
    val allCorePermsOk = a11yOk && overlayOk && notifOk

    var showAllPerms by remember { mutableStateOf(false) }
    var skipEnabled by remember { mutableStateOf(repo.prefs.adSkipEnabled) }
    var ballEnabled by remember { mutableStateOf(repo.prefs.floatingBallEnabled) }
    var ballAlpha by remember { mutableIntStateOf(repo.prefs.ballAlpha) }
    var debugEnabled by remember { mutableStateOf(repo.prefs.debugOverlayEnabled) }

    val dedicatedCount = policies.count { it.mode == AppPolicyMode.DEDICATED }
    val bypassCount = policies.count { it.mode == AppPolicyMode.BYPASS }
    val todayCount = remember(history) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        history.count { it.timestamp >= cal.timeInMillis }
    }
    val running = a11yOk && skipEnabled

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1) GKD / Seal 风格纯色阶主开关卡（无渐变、无硬描边）
        TonalCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = if (running) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            cornerRadius = 28.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(
                    imageVector = if (running) Icons.Rounded.VerifiedUser else Icons.Rounded.PauseCircleOutline,
                    contentDescription = null,
                    tint = if (running) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(32.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (running) "运行中" else if (!a11yOk) "未开启无障碍" else "已暂停",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (running) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text(
                        text = "专项 $dedicatedCount · 白名单 $bypassCount · 豁免 ${suppressions.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (running) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Switch(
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
            }
        }

        // 2) 极简双列计数卡
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TonalCard(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                cornerRadius = 24.dp,
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "今日跳过",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = todayCount.toString(),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            TonalCard(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                cornerRadius = 24.dp,
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "7 天累计",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = history.size.toString(),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // 3) 权限状态（全部核心权限就绪时自动收起为 1 行极简条，避免首页杂乱）
        TonalCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = if (allCorePermsOk) {
                MaterialTheme.colorScheme.surfaceContainerLow
            } else {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            },
            cornerRadius = 24.dp,
            onClick = { showAllPerms = !showAllPerms },
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (allCorePermsOk) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column {
                            Text(
                                text = if (allCorePermsOk) {
                                    if (secureOk) "权限与防杀自愈已就绪" else "基础权限已就绪"
                                } else {
                                    "尚有必需权限未开启"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (allCorePermsOk && !showAllPerms) {
                                Text(
                                    text = if (secureOk) "点击管理权限" else "可选：点击复制 ADB 自愈授权命令",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Icon(
                        imageVector = if (showAllPerms || !allCorePermsOk) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                AnimatedVisibility(visible = showAllPerms || !allCorePermsOk) {
                    Column(
                        modifier = Modifier.padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!a11yOk || showAllPerms) {
                            PermRow(
                                title = "无障碍服务",
                                subtitle = "核心广告识别必需",
                                ok = a11yOk,
                                actionLabel = if (a11yOk) "已开启" else "去开启",
                                onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                            )
                        }
                        if (!overlayOk || showAllPerms) {
                            PermRow(
                                title = "悬浮窗权限",
                                subtitle = "侧边细条与调试浮层",
                                ok = overlayOk,
                                actionLabel = if (overlayOk) "已允许" else "去授权",
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                                    )
                                },
                            )
                        }
                        if (!notifOk || showAllPerms) {
                            PermRow(
                                title = "通知权限",
                                subtitle = "后台保活与快捷反馈",
                                ok = notifOk,
                                actionLabel = if (notifOk) "已允许" else "去授权",
                                onClick = onRequestNotificationPerm,
                            )
                        }
                        if (showAllPerms || !secureOk) {
                            PermRow(
                                title = "无障碍防杀自愈（可选）",
                                subtitle = "ADB 授权 WRITE_SECURE_SETTINGS",
                                ok = secureOk,
                                actionLabel = if (secureOk) "已激活" else "复制命令",
                                onClick = {
                                    val cmd = "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
                                    copyToClipboard(context, "adb_grant", cmd)
                                    Toast.makeText(context, "已复制 ADB 授权命令", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }
                }
            }
        }

        // 4) 侧边细条与调试控制
        SectionLabel("悬浮与调试")
        TonalCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            cornerRadius = 24.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SwitchRow(
                    title = "侧边隐形细条",
                    subtitle = "贴边半透明隐藏 · 轻点展开菜单 · 长按抓漏判",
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

                AnimatedVisibility(visible = ballEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("细条不透明度", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$ballAlpha%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = ballAlpha.toFloat(),
                            onValueChange = { v ->
                                val step = (v / 5f).roundToInt() * 5
                                ballAlpha = step.coerceIn(15, 100)
                                repo.prefs.ballAlpha = ballAlpha
                                if (overlayOk) FloatingBallService.startOrUpdate(context)
                            },
                            valueRange = 15f..100f,
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                SwitchRow(
                    title = "实时调试浮层",
                    subtitle = "右上角显示当前路由、节点数与视觉指标",
                    checked = debugEnabled,
                    onCheckedChange = { on ->
                        debugEnabled = on
                        repo.prefs.debugOverlayEnabled = on
                        if (overlayOk) FloatingBallService.startOrUpdate(context)
                    },
                )
            }
        }

        Spacer(Modifier.height(104.dp))
    }
}

@Composable
private fun PermRow(
    title: String,
    subtitle: String,
    ok: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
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
        if (ok) {
            TextButton(onClick = onClick) { Text(actionLabel) }
        } else {
            FilledTonalButton(onClick = onClick) { Text(actionLabel) }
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
