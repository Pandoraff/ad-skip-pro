package com.adskip.pro.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * 米跳跳 Warm Milk-Rice Soft Bento 配色规范：
 * - 浅色：奶米白底 #F7F6F2 + 纯白浮起 Bento 卡片 #FFFFFF + 薄荷绿主色 #10B981 + 暖黄点缀 #FFE8A3
 * - 深色：柔和炭黑底 #121316 + 层次卡片 #1B1D22 + 清爽薄荷绿 #34D399
 */
object RiceColors {
    val Mint = Color(0xFF10B981)
    val MintDark = Color(0xFF34D399)
    val MintSoft = Color(0xFFE7F7F0)
    val ButterYellow = Color(0xFFFFE8A3)
    val Coral = Color(0xFFFF8A65)
    val Sky = Color(0xFF4F8FF7)
    val Amber = Color(0xFFF59E0B)
    val Violet = Color(0xFF8B5CF6)
    val Rose = Color(0xFFEC4899)
    val Ink = Color(0xFF1E2024)
    val Muted = Color(0xFF8A8D93)
}

private val RiceLightScheme = lightColorScheme(
    primary = Color(0xFF10B981),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7F7F0),
    onPrimaryContainer = Color(0xFF065F46),
    secondary = Color(0xFF5A6577),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEFEEE9),
    onSecondaryContainer = Color(0xFF1E2024),
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF3C8),
    onTertiaryContainer = Color(0xFF78350F),
    background = Color(0xFFF7F6F2),
    onBackground = Color(0xFF1E2024),
    surface = Color(0xFFF7F6F2),
    onSurface = Color(0xFF1E2024),
    surfaceVariant = Color(0xFFECEAE3),
    onSurfaceVariant = Color(0xFF787C84),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF2F1EC),
    surfaceContainerHigh = Color(0xFFEBE9E2),
    surfaceContainerHighest = Color(0xFFE3E0D7),
    outline = Color(0xFFD6D3C9),
    outlineVariant = Color(0xFFEBE9E2),
    error = Color(0xFFEF4444),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF991B1B),
)

private val RiceDarkScheme = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF022C22),
    primaryContainer = Color(0xFF064E3B),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFF9CA3AF),
    onSecondary = Color(0xFF181A1F),
    secondaryContainer = Color(0xFF252830),
    onSecondaryContainer = Color(0xFFF3F4F6),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF451A03),
    tertiaryContainer = Color(0xFF3D3219),
    onTertiaryContainer = Color(0xFFFDE68A),
    background = Color(0xFF121316),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF121316),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF262932),
    onSurfaceVariant = Color(0xFF9CA3AF),
    surfaceContainerLowest = Color(0xFF15171C),
    surfaceContainerLow = Color(0xFF1B1D22),
    surfaceContainer = Color(0xFF20232A),
    surfaceContainerHigh = Color(0xFF272A33),
    surfaceContainerHighest = Color(0xFF303440),
    outline = Color(0xFF393E4A),
    outlineVariant = Color(0xFF282B34),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF451A1A),
    onErrorContainer = Color(0xFFFECACA),
)

@Composable
fun AdSkipProTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    MaterialTheme(
        colorScheme = if (darkTheme) RiceDarkScheme else RiceLightScheme,
        content = content,
    )
}

/** Soft Bento 卡片：极柔和悬浮阴影、无硬描边、大圆角 */
@Composable
fun TonalCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    cornerRadius: Dp = 24.dp,
    elevation: Dp? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val shape = RoundedCornerShape(cornerRadius)
    val shadowDp = elevation ?: if (isDark) 0.dp else 10.dp
    val shadowMod = if (shadowDp > 0.dp) {
        modifier.shadow(
            elevation = shadowDp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.06f),
            spotColor = Color.Black.copy(alpha = 0.07f),
            clip = false,
        )
    } else {
        modifier
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = shadowMod,
            shape = shape,
            color = containerColor,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(content = content)
        }
    } else {
        Surface(
            modifier = shadowMod,
            shape = shape,
            color = containerColor,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(content = content)
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp),
    )
}
