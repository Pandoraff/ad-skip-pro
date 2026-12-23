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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LinearScale
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.data.AppRepository
import com.adskip.pro.service.FloatingBallService
import com.adskip.pro.service.KeepAliveManager
import java.util.Calendar
import java.util.Locale

@Composable
fun HomeTab(
    repo: AppRepository,
    refreshTick: Int,
    onRequestNotificationPerm: () -> Unit,
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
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

    val (todayCount, sparkline7d) = remember(history) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayStart = cal.timeInMillis
        val dayMs = 86_400_000L
        val counts = IntArray(7)
        var today = 0
        for (rec in history) {
            if (rec.timestamp >= todayStart) today++
            val diffDays = ((todayStart - rec.timestamp + dayMs - 1) / dayMs).toInt()
            if (diffDays in 0..6) {
                counts[6 - diffDays]++
            }
        }
        today to counts.toList()
    }

    val estimatedSavedText = remember(history.size) {
        val totalSec = history.size * 3.0
        if (totalSec >= 60.0) {
            String.format(Locale.US, "%.1fm", totalSec / 60.0)
        } else {
            "${totalSec.toInt()}s"
        }
    }

    val running = a11yOk && skipEnabled

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1) 主状态 Hero 卡片（暖奶油黄圆底 + 奶白米粒吉祥物 + 简洁开关）
        TonalCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 28.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 14.dp, top = 16.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = when {
                                running -> "正在守护"
                                !a11yOk -> "未开无障碍"
                                else -> "已暂停"
                            },
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "专项 $dedicatedCount · 白名单 $bypassCount · 豁免 ${suppressions.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = skipEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            uncheckedBorderColor = Color.Transparent,
                        ),
                        onCheckedChange = { on ->
                            skipEnabled = on
                            repo.prefs.adSkipEnabled = on
                            if (on) {
                                KeepAliveManager.scheduleWatch(context)
                                if ((a11yOk || overlayOk) && (ballEnabled || debugEnabled)) FloatingBallService.ensureRunning(context)
                            } else {
                                KeepAliveManager.cancelWatch(context)
                                if (!ballEnabled && !debugEnabled) FloatingBallService.stop(context)
                                else if (a11yOk || overlayOk) FloatingBallService.ensureRunning(context)
                            }
                        },
                    )
                }

                RiceMascotIcon(
                    showBackdropCircle = true,
                    backdropColor = if (running) {
                        if (isDark) Color(0xFF3F351C) else RiceColors.ButterYellow
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    modifier = Modifier.size(102.dp),
                )
            }
        }

        // 2) 双列 Bento 数据卡片（左：今日跳过 + 迷你曲线；右：7 天累计 / 约省下）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TonalCard(
                modifier = Modifier.weight(1f),
                cornerRadius = 24.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "今日跳过",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = todayCount.toString(),
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    MiniSparkline(
                        values = sparkline7d,
                        lineColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp),
                    )
                }
            }
            TonalCard(
                modifier = Modifier.weight(1f),
                cornerRadius = 24.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "7 天累计省下",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = estimatedSavedText,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "共跳过 ${history.size} 次广告",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // 3) 权限状态极简胶囊条（就绪时 1 行收起，点击可管理或复制 ADB 自愈命令）
        TonalCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = if (allCorePermsOk) {
                if (isDark) Color(0xFF142720) else RiceColors.MintSoft
            } else {
                MaterialTheme.colorScheme.tertiaryContainer
            },
            cornerRadius = 20.dp,
            elevation = 0.dp,
            onClick = { showAllPerms = !showAllPerms },
        ) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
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
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (allCorePermsOk) MaterialTheme.colorScheme.primary else RiceColors.Amber,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (allCorePermsOk) Icons.Rounded.Check else Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Column {
                            Text(
                                text = if (allCorePermsOk) {
                                    if (secureOk) "权限与防杀自愈已就绪" else "全部核心权限已就绪"
                                } else {
                                    "尚有必需权限未开启"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (allCorePermsOk) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                },
                            )
                        }
                    }
                    Icon(
                        imageVector = if (showAllPerms || !allCorePermsOk) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = if (allCorePermsOk) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.7f)
                        },
                    )
                }

                AnimatedVisibility(visible = showAllPerms || !allCorePermsOk) {
                    Column(
                        modifier = Modifier.padding(top = 12.dp),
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
                                subtitle = "侧边玻璃条与调试浮层",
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

        // 4) 悬浮侧边玻璃条与实时调试分组卡片（含液态玻璃透明度滑块 + 实时微缩预览）
        TonalCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 24.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SoftSquareIcon(
                        icon = Icons.Rounded.LinearScale,
                        backgroundColor = if (isDark) Color(0xFF283430) else Color(0xFFE7F7F0),
                        iconTint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("侧边玻璃条", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text("轻点展开菜单 · 长按抓漏判", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = ballEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            uncheckedBorderColor = Color.Transparent,
                        ),
                        onCheckedChange = { on ->
                            ballEnabled = on
                            repo.prefs.floatingBallEnabled = on
                            if (a11yOk || overlayOk) {
                                if (on || skipEnabled || debugEnabled) FloatingBallService.ensureRunning(context)
                                else FloatingBallService.stop(context)
                            }
                        },
                    )
                }

                AnimatedVisibility(visible = ballEnabled) {
                    Column(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "玻璃透明度",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MiniGlassHandlePreview(opacityFraction = ballAlpha / 100f)
                                Text(
                                    "$ballAlpha%",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        LiquidGlassOpacitySlider(
                            valuePercent = ballAlpha,
                            onValueChange = { step ->
                                ballAlpha = step
                                repo.prefs.ballAlpha = step
                                FloatingBallService.updateHandleAppearanceIfRunning()
                            },
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SoftSquareIcon(
                        icon = Icons.Rounded.Terminal,
                        backgroundColor = if (isDark) Color(0xFF282B36) else Color(0xFFF0F1F5),
                        iconTint = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("调试浮层", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text("右上角实时显示路由与视觉指标", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = debugEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            uncheckedBorderColor = Color.Transparent,
                        ),
                        onCheckedChange = { on ->
                            debugEnabled = on
                            repo.prefs.debugOverlayEnabled = on
                            if (a11yOk || overlayOk) FloatingBallService.ensureRunning(context)
                        },
                    )
                }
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
        Switch(
            checked = checked,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                uncheckedBorderColor = Color.Transparent,
            ),
            onCheckedChange = onCheckedChange,
        )
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
