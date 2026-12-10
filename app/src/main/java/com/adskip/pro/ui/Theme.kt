package com.adskip.pro.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object AdSkipColors {
    val Canvas = Color(0xFFF5F8F7)
    val CardBg = Color(0xFFFFFFFF)
    val CardBorder = Color(0xFFE2ECE9)
    val Divider = Color(0xFFEDF3F1)

    val Emerald = Color(0xFF059669)
    val EmeraldBright = Color(0xFF10B981)
    val Teal = Color(0xFF0D9488)
    val MintSoft = Color(0xFFD1FAE5)
    val MintWash = Color(0xFFECFDF5)

    val SlateTitle = Color(0xFF0F172A)
    val SlateBody = Color(0xFF475569)
    val SlateMuted = Color(0xFF64748B)
    val SlateChipBg = Color(0xFFF1F5F9)

    val AmberBg = Color(0xFFFEF3C7)
    val AmberText = Color(0xFFB45309)
    val RoseBg = Color(0xFFFFE4E6)
    val RoseText = Color(0xFFBE123C)

    val HeroActiveBrush = Brush.linearGradient(
        colors = listOf(Color(0xFF059669), Color(0xFF0D9488)),
    )
    val HeroPausedBrush = Brush.linearGradient(
        colors = listOf(Color(0xFF334155), Color(0xFF475569)),
    )
}

private val AdSkipLightScheme = lightColorScheme(
    primary = AdSkipColors.Emerald,
    onPrimary = Color.White,
    primaryContainer = AdSkipColors.MintSoft,
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = AdSkipColors.Teal,
    onSecondary = Color.White,
    secondaryContainer = AdSkipColors.MintWash,
    onSecondaryContainer = Color(0xFF115E59),
    tertiary = AdSkipColors.AmberText,
    tertiaryContainer = AdSkipColors.AmberBg,
    background = AdSkipColors.Canvas,
    onBackground = AdSkipColors.SlateTitle,
    surface = AdSkipColors.CardBg,
    onSurface = AdSkipColors.SlateTitle,
    surfaceVariant = Color(0xFFEEF4F2),
    onSurfaceVariant = AdSkipColors.SlateBody,
    outline = Color(0xFFCBD5E1),
    outlineVariant = AdSkipColors.CardBorder,
    error = AdSkipColors.RoseText,
    errorContainer = AdSkipColors.RoseBg,
    onErrorContainer = AdSkipColors.RoseText,
)

@Composable
fun AdSkipProTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AdSkipLightScheme,
        content = content,
    )
}

@Composable
fun CleanCard(
    modifier: Modifier = Modifier,
    containerColor: Color = AdSkipColors.CardBg,
    borderColor: Color = AdSkipColors.CardBorder,
    cornerRadius: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        content = content,
    )
}

@Composable
fun StatusBadge(
    text: String,
    bgColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
        )
    }
}

@Composable
fun SectionTitle(title: String, subtitle: String? = null) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = AdSkipColors.SlateTitle,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = AdSkipColors.SlateMuted,
            )
        }
    }
}
