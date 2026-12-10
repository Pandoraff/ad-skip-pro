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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.data.AppRepository
import com.adskip.pro.data.PrefsManager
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

    var skipEnabled by remember { mutableStateOf(repo.prefs.adSkipEnabled) }
    var ballEnabled by remember { mutableStateOf(repo.prefs.floatingBallEnabled) }
    var ballAlpha by remember { mutableIntStateOf(repo.prefs.ballAlpha) }
    var ballStyle by remember { mutableStateOf(repo.prefs.ballStyle) }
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
        val startOfDay = cal.timeInMillis
        history.count { it.timestamp >= startOfDay }
    }
    val running = a11yOk && skipEnabled

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1) 翡翠青绿 Hero 状态总览卡
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(if (running) AdSkipColors.HeroActiveBrush else AdSkipColors.HeroPausedBrush)
                .padding(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Column {
                            Text(
                                text = if (running) "净跃防护运行中" else if (!a11yOk) "等待开启无障碍" else "自动跳过已暂停",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                text = "专项引擎 $dedicatedCount 个 · 白名单 $bypassCount 个 · 豁免 ${suppressions.size} 条",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                            )
                        }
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
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AdSkipColors.Emerald,
                            checkedTrackColor = Color.White,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color.White.copy(alpha = 0.25f),
                            uncheckedBorderColor = Color.Transparent,
                        ),
                    )
                }
            }
        }

        // 2) 双列数据统计卡
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricCard(
                modifier = Modifier.weight(1f),
                title = "今日已跳过",
                value = todayCount.toString(),
                unit = "次",
                icon = Icons.Rounded.Bolt,
                iconBg = AdSkipColors.MintWash,
                iconTint = AdSkipColors.Emerald,
            )
            MetricCard(
                modifier = Modifier.weight(1f),
                title = "7 天累计拦截",
                value = history.size.toString(),
                unit = "次",
                icon = Icons.Rounded.Timeline,
                iconBg = Color(0xFFE0F2FE),
                iconTint = Color(0xFF0284C7),
            )
        }

        // 3) 权限与防杀自愈卡片
        CleanCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle("权限与防杀守护", "保持无障碍稳定运行不掉线")
                PermRow(
                    title = "无障碍服务（必需）",
                    ok = a11yOk,
                    actionLabel = if (a11yOk) "已开启" else "去开启",
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                )
                HorizontalDivider(color = AdSkipColors.Divider)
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
                HorizontalDivider(color = AdSkipColors.Divider)
                PermRow(
                    title = "通知权限（常驻保活 & 快捷反馈）",
                    ok = notifOk,
                    actionLabel = if (notifOk) "已允许" else "去授权",
                    onClick = onRequestNotificationPerm,
                )
                HorizontalDivider(color = AdSkipColors.Divider)
                PermRow(
                    title = "无障碍防杀自愈（ADB 授权）",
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

        // 4) 悬浮按钮与调试控制卡片
        CleanCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle("悬浮按钮与调试", "单击展开微菜单 · 长按抓漏判 · 双击回主页")

                SwitchRow(
                    title = "显示毛玻璃悬浮按钮",
                    subtitle = "深曜石半透明外观，可随时展开快捷操作或抓取漏判",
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("外观形态", style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateBody)
                        FilterChip(
                            selected = ballStyle == PrefsManager.BALL_STYLE_ORB,
                            onClick = {
                                ballStyle = PrefsManager.BALL_STYLE_ORB
                                repo.prefs.ballStyle = ballStyle
                                if (overlayOk) FloatingBallService.startOrUpdate(context)
                            },
                            label = { Text("极简圆球") },
                        )
                        FilterChip(
                            selected = ballStyle == PrefsManager.BALL_STYLE_PILL,
                            onClick = {
                                ballStyle = PrefsManager.BALL_STYLE_PILL
                                repo.prefs.ballStyle = ballStyle
                                if (overlayOk) FloatingBallService.startOrUpdate(context)
                            },
                            label = { Text("磨砂胶囊") },
                        )
                    }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("悬浮按钮不透明度", style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateBody)
                            Text("$ballAlpha%", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = AdSkipColors.Emerald)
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

                HorizontalDivider(color = AdSkipColors.Divider)

                SwitchRow(
                    title = "实时调试浮层",
                    subtitle = "屏幕右上角显示路由模式、节点数与视觉命中指标",
                    checked = debugEnabled,
                    onCheckedChange = { on ->
                        debugEnabled = on
                        repo.prefs.debugOverlayEnabled = on
                        if (overlayOk) FloatingBallService.startOrUpdate(context)
                    },
                )
            }
        }

        // 5) 红果双端开箱适配提示卡
        CleanCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = AdSkipColors.MintWash,
            borderColor = AdSkipColors.MintSoft,
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = AdSkipColors.Emerald,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        "已内置红果双端（短剧 / 漫剧）开箱适配",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF065F46),
                    )
                }
                Text(
                    "• 红果免费短剧与红果免费漫剧自动挂载 M5 短剧引擎 + M6 横竖屏视觉兜底。\n" +
                        "• 其余应用走轻量通用开屏与摇一摇规则；误点可在「历史」一键放行，漏跳长按悬浮球反馈。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF047857),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun MetricCard(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    unit: String,
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
) {
    CleanCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateMuted)
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(iconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(17.dp))
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = AdSkipColors.SlateTitle,
                )
                Text(
                    text = unit,
                    style = MaterialTheme.typography.bodySmall,
                    color = AdSkipColors.SlateMuted,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun PermRow(title: String, ok: Boolean, actionLabel: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = AdSkipColors.SlateTitle)
            Text(
                text = if (ok) "状态正常" else "尚未授权",
                style = MaterialTheme.typography.labelSmall,
                color = if (ok) AdSkipColors.Emerald else AdSkipColors.RoseText,
            )
        }
        if (ok) {
            OutlinedButton(
                onClick = onClick,
                shape = RoundedCornerShape(999.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, AdSkipColors.MintSoft),
            ) {
                Text(actionLabel, color = AdSkipColors.Emerald, style = MaterialTheme.typography.labelMedium)
            }
        } else {
            Button(
                onClick = onClick,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AdSkipColors.Emerald),
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium)
            }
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
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = AdSkipColors.SlateTitle)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateMuted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
