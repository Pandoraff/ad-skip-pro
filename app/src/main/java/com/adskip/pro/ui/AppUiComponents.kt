package com.adskip.pro.ui

import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.adskip.pro.R
import kotlin.math.roundToInt

/**
 * 复用方案 1 奶白米粒小可爱吉祥物（用于 TopBar 与首页 Hero 卡片）
 */
@Composable
fun RiceMascotIcon(
    modifier: Modifier = Modifier,
    showBackdropCircle: Boolean = false,
    backdropColor: Color = RiceColors.ButterYellow,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        if (showBackdropCircle) {
            Box(
                modifier = Modifier
                    .fillMaxSize(0.84f)
                    .clip(CircleShape)
                    .background(backdropColor),
            )
        }
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_foreground),
            contentDescription = "米跳跳",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * 真实 App 图标组件（异步缓存 PackageManager 图标；取不到时平滑回退到马卡龙首字徽章）
 */
private val appIconCache = mutableMapOf<String, androidx.compose.ui.graphics.ImageBitmap?>()

@Composable
fun AppBadgeIcon(
    packageName: String,
    appName: String,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val iconBitmap = remember(packageName) {
        if (appIconCache.containsKey(packageName)) {
            appIconCache[packageName]
        } else {
            val loaded = runCatching {
                val drawable: Drawable = context.packageManager.getApplicationIcon(packageName)
                drawable.toBitmap(width = 112, height = 112).asImageBitmap()
            }.getOrNull()
            appIconCache[packageName] = loaded
            loaded
        }
    }

    val shape = RoundedCornerShape(size * 0.28f)
    if (iconBitmap != null) {
        Image(
            bitmap = iconBitmap,
            contentDescription = appName,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape),
        )
    } else {
        val palettes = remember {
            listOf(
                Color(0xFFE7F7F0) to Color(0xFF059669),
                Color(0xFFFFF3C8) to Color(0xFFB45309),
                Color(0xFFEAF2FF) to Color(0xFF2563EB),
                Color(0xFFFDE8EF) to Color(0xFFDB2777),
                Color(0xFFF1ECFF) to Color(0xFF7C3AED),
            )
        }
        val (bg, fg) = palettes[(packageName.hashCode().let { if (it < 0) -it else it }) % palettes.size]
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(bg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = appName.trim().firstOrNull()?.toString() ?: "A",
                color = fg,
                fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.42f).sp,
            )
        }
    }
}

/**
 * 彩色圆角方形图标徽章（iOS / Craft 风格设置列表）
 */
@Composable
fun SoftSquareIcon(
    icon: ImageVector,
    backgroundColor: Color,
    iconTint: Color = Color.White,
    size: Dp = 34.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(backgroundColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

/**
 * 圆角胶囊分段控制器（替代尖锐的默认 TabRow，带弹性白色滑块）
 */
@Composable
fun PillSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val trackColor = if (isDark) MaterialTheme.colorScheme.surfaceContainer else Color(0xFFEFEEE9)
    val thumbColor = if (isDark) MaterialTheme.colorScheme.surfaceContainerHighest else Color.White

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(CircleShape)
            .background(trackColor)
            .padding(4.dp),
    ) {
        val count = options.size.coerceAtLeast(1)
        val segWidth = maxWidth / count
        val offsetX by animateDpAsState(
            targetValue = segWidth * selectedIndex,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
            label = "segment_thumb",
        )

        Box(
            modifier = Modifier
                .offset(x = offsetX)
                .width(segWidth)
                .fillMaxHeight()
                .then(
                    if (!isDark) {
                        Modifier.shadow(
                            elevation = 4.dp,
                            shape = CircleShape,
                            ambientColor = Color.Black.copy(alpha = 0.08f),
                            spotColor = Color.Black.copy(alpha = 0.08f),
                        )
                    } else {
                        Modifier
                    },
                )
                .clip(CircleShape)
                .background(thumbColor),
        )

        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { idx, label ->
                val active = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable { onSelect(idx) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 迷你趋势折线图（用于首页「今日跳过」Bento 卡片）
 */
@Composable
fun MiniSparkline(
    values: List<Int>,
    lineColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        if (values.size < 2) return@Canvas
        val maxVal = (values.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
        val w = size.width
        val h = size.height
        val padTop = h * 0.14f
        val padBot = h * 0.12f
        val drawH = (h - padTop - padBot).coerceAtLeast(1f)
        val stepX = w / (values.size - 1)

        val linePath = Path()
        val fillPath = Path()
        values.forEachIndexed { i, v ->
            val x = i * stepX
            val y = padTop + drawH * (1f - v / maxVal)
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                val prevX = (i - 1) * stepX
                val prevY = padTop + drawH * (1f - values[i - 1] / maxVal)
                val cx = (prevX + x) * 0.5f
                linePath.cubicTo(cx, prevY, cx, y, x, y)
                fillPath.cubicTo(cx, prevY, cx, y, x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.24f), lineColor.copy(alpha = 0.0f)),
            ),
        )
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

/**
 * 实时透明预览：液态玻璃侧边细条迷你缩略图（随着首页滑块调节即时变化透明度）
 */
@Composable
fun MiniGlassHandlePreview(
    opacityFraction: Float,
    modifier: Modifier = Modifier,
) {
    val alpha = opacityFraction.coerceIn(0.15f, 1f)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Box(
        modifier = modifier
            .size(width = 30.dp, height = 24.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isDark) Color(0xFF282D38) else Color(0xFFE7F0EC)),
        contentAlignment = Alignment.CenterEnd,
    ) {
        // 细微斜纹底衬，让低透明度时也能清晰看出穿透玻璃效果
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stripeColor = if (isDark) Color.White.copy(alpha = 0.12f) else Color(0xFF10B981).copy(alpha = 0.24f)
            drawRoundRect(
                color = stripeColor,
                topLeft = Offset(3.dp.toPx(), 5.dp.toPx()),
                size = Size(16.dp.toPx(), 4.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx()),
            )
            drawRoundRect(
                color = stripeColor,
                topLeft = Offset(3.dp.toPx(), 13.dp.toPx()),
                size = Size(12.dp.toPx(), 4.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx()),
            )
            // 迷你玻璃细条主体（随 alpha 实时改变透明度）
            val barW = 5.5.dp.toPx()
            val barH = 18.dp.toPx()
            val barLeft = size.width - barW - 3.dp.toPx()
            val barTop = (size.height - barH) * 0.5f
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.16f * alpha),
                topLeft = Offset(barLeft, barTop + 1.dp.toPx()),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f),
            )
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (0.95f * alpha).coerceIn(0.12f, 0.98f)),
                        Color(0xFFB5EFE0).copy(alpha = (0.72f * alpha).coerceIn(0.10f, 0.90f)),
                    ),
                    start = Offset(barLeft, barTop),
                    end = Offset(barLeft + barW, barTop + barH),
                ),
                topLeft = Offset(barLeft, barTop),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f),
            )
            drawRoundRect(
                color = Color.White.copy(alpha = (0.90f * alpha).coerceIn(0.20f, 0.95f)),
                topLeft = Offset(barLeft, barTop),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f),
                style = Stroke(width = 0.8.dp.toPx()),
            )
        }
    }
}

/**
 * 首页专属：Apple 液态玻璃透明度调节滑块
 * - 轨道内带柔和棋盘/刻度透底纹路，拖拽滑块时「液态玻璃胶囊旋钮」与「已填充玻璃轨」
 *   的透明度会实时从 15%（极透晶莹）连续过渡到 100%（饱满凝霜）；
 * - Android 13+ 使用 AGSL RuntimeShader 渲染 135° 双层镜面高光、弯月反光与边缘棱镜色散。
 */
@Composable
fun LiquidGlassOpacitySlider(
    valuePercent: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    minPercent: Int = 15,
    maxPercent: Int = 100,
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val latestOnChange by rememberUpdatedState(onValueChange)

    val fraction = ((valuePercent - minPercent).toFloat() / (maxPercent - minPercent).coerceAtLeast(1)).coerceIn(0f, 1f)
    val glassAlpha = (valuePercent / 100f).coerceIn(0.15f, 1f)

    var isPressed by remember { mutableStateOf(false) }
    val pressProgress by animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 460f),
        label = "glass_slider_press",
    )

    val thumbShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_GLASS_THUMB_AGSL) }.getOrNull()
        } else {
            null
        }
    }

    val trackH = 14.dp
    val thumbBaseW = 40.dp
    val thumbBaseH = 26.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .pointerInput(minPercent, maxPercent) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val halfThumbPx = with(density) { (thumbBaseW * 0.5f).toPx() }
                    val usableW = (size.width - halfThumbPx * 2f).coerceAtLeast(1f)
                    var lastStep = valuePercent

                    fun emitFromX(x: Float) {
                        val f = ((x - halfThumbPx) / usableW).coerceIn(0f, 1f)
                        val raw = minPercent + f * (maxPercent - minPercent)
                        val stepped = ((raw / 5f).roundToInt() * 5).coerceIn(minPercent, maxPercent)
                        if (stepped != lastStep) {
                            lastStep = stepped
                            latestOnChange(stepped)
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }

                    isPressed = true
                    emitFromX(down.position.x)
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        change.consume()
                        emitFromX(change.position.x)
                    }
                    isPressed = false
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val totalW = constraints.maxWidth.toFloat()
        val totalH = constraints.maxHeight.toFloat()
        val thumbW = with(density) { thumbBaseW.toPx() } * (1f + pressProgress * 0.14f)
        val thumbH = with(density) { thumbBaseH.toPx() } * (1f + pressProgress * 0.10f)
        val halfThumbRest = with(density) { (thumbBaseW * 0.5f).toPx() }
        val usableW = (totalW - halfThumbRest * 2f).coerceAtLeast(1f)
        val centerX = halfThumbRest + fraction * usableW
        val centerY = totalH * 0.5f
        val trackHeightPx = with(density) { trackH.toPx() }
        val trackTop = (totalH - trackHeightPx) * 0.5f

        val trackBg = if (isDark) Color(0xFF262A34) else Color(0xFFECEAE3)
        val checkerDot = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.07f)

        Canvas(modifier = Modifier.fillMaxSize()) {
            // 1) 轨道底槽
            drawRoundRect(
                color = trackBg,
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackHeightPx),
                cornerRadius = CornerRadius(trackHeightPx * 0.5f),
            )

            // 2) 轨道内极淡透明格点纹理（穿透液态玻璃旋钮时直观呈现透明度变化）
            val step = 6.dp.toPx()
            val dotR = 1.6.dp.toPx()
            var col = 0
            var gx = 8.dp.toPx()
            while (gx < size.width - 8.dp.toPx()) {
                val gy = if (col % 2 == 0) trackTop + 4.dp.toPx() else trackTop + trackHeightPx - 4.dp.toPx()
                drawCircle(color = checkerDot, radius = dotR, center = Offset(gx, gy))
                gx += step
                col++
            }

            // 3) 已激活段（随透明度同步变化的薄荷玻璃进度条）
            val fillW = centerX.coerceIn(trackHeightPx, size.width)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        RiceColors.Mint.copy(alpha = (0.28f + glassAlpha * 0.45f).coerceIn(0.22f, 0.85f)),
                        RiceColors.Mint.copy(alpha = (0.20f + glassAlpha * 0.72f).coerceIn(0.20f, 0.95f)),
                    ),
                ),
                topLeft = Offset(0f, trackTop),
                size = Size(fillW, trackHeightPx),
                cornerRadius = CornerRadius(trackHeightPx * 0.5f),
            )

            // 4) 液态玻璃胶囊旋钮（实时反映当前透明度！）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && thumbShader != null) {
                thumbShader.setFloatUniform("uCenter", centerX, centerY)
                thumbShader.setFloatUniform("uHalfSize", thumbW * 0.5f, thumbH * 0.5f)
                thumbShader.setFloatUniform("uOpacity", glassAlpha)
                thumbShader.setFloatUniform("uPressed", pressProgress)
                thumbShader.setFloatUniform("uDark", if (isDark) 1f else 0f)
                drawRect(brush = ShaderBrush(thumbShader))
            } else {
                val left = centerX - thumbW * 0.5f
                val top = centerY - thumbH * 0.5f
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.14f * glassAlpha),
                    topLeft = Offset(left, top + 2.dp.toPx()),
                    size = Size(thumbW, thumbH),
                    cornerRadius = CornerRadius(thumbH * 0.5f),
                )
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = (0.94f * glassAlpha).coerceIn(0.14f, 0.96f)),
                            Color(0xFFD8F3E8).copy(alpha = (0.68f * glassAlpha).coerceIn(0.12f, 0.88f)),
                        ),
                    ),
                    topLeft = Offset(left, top),
                    size = Size(thumbW, thumbH),
                    cornerRadius = CornerRadius(thumbH * 0.5f),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = (0.85f * glassAlpha).coerceIn(0.28f, 0.95f)),
                    topLeft = Offset(left, top),
                    size = Size(thumbW, thumbH),
                    cornerRadius = CornerRadius(thumbH * 0.5f),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            }
        }
    }
}

/**
 * 液态玻璃透明度滑块旋钮 AGSL 着色器：
 * - uOpacity 直接映射用户当前调节的透明度（0.15..1.0）：
 *   低透明度时呈极致清透水珠感（轨道格点与色条透视可见），
 *   高透明度时呈饱满凝霜白玻璃感 + 135° 双层镜面高光 + 边缘微妙棱镜色散。
 */
private const val LIQUID_GLASS_THUMB_AGSL = """
    uniform float2 uCenter;
    uniform float2 uHalfSize;
    uniform float uOpacity;
    uniform float uPressed;
    uniform float uDark;

    float sdPill(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    half4 main(float2 fragCoord) {
        float2 p = fragCoord - uCenter;
        float r = min(uHalfSize.x, uHalfSize.y);
        float dist = sdPill(p, uHalfSize, r);

        // 柔和浮动接触阴影（随透明度增强）
        float shadowDist = sdPill(p - float2(0.0, 2.5), uHalfSize, r);
        float shadowA = exp(-max(shadowDist, 0.0) * 0.20) * (0.09 + uOpacity * 0.16);

        float mask = 1.0 - smoothstep(-0.9, 0.9, dist);
        if (mask <= 0.002) {
            if (shadowA <= 0.004) return half4(0.0);
            return half4(0.0, 0.0, 0.0, half(shadowA));
        }

        float edgeDepth = max(0.0, -dist);
        float eps = 0.9;
        float gx = sdPill(p + float2(eps, 0.0), uHalfSize, r) - sdPill(p - float2(eps, 0.0), uHalfSize, r);
        float gy = sdPill(p + float2(0.0, eps), uHalfSize, r) - sdPill(p - float2(0.0, eps), uHalfSize, r);
        float2 normal = normalize(float2(gx, gy) + float2(1e-5));

        float2 light1 = normalize(float2(-0.72, -0.69));
        float2 light2 = normalize(float2(0.72, 0.69));
        float spec1 = pow(max(dot(normal, light1), 0.0), 2.3);
        float spec2 = pow(max(dot(normal, light2), 0.0), 3.1);

        float borderRing = 1.0 - smoothstep(0.0, 2.6, edgeDepth);
        float innerBevel = 1.0 - smoothstep(0.0, max(r * 0.68, 5.0), edgeDepth);

        // 顶部柔和液态受光弧面
        float ny = p.y / max(uHalfSize.y, 1.0);
        float topGloss = smoothstep(0.35, -0.95, ny) * (0.28 + uOpacity * 0.18);

        // 边缘轻微青蓝 / 珠光棱镜色散
        half3 prism = mix(half3(1.0, 1.0, 1.0), half3(0.68, 0.96, 1.0), half(spec1 * 0.62));
        prism = mix(prism, half3(1.0, 0.91, 0.98), half(spec2 * 0.50));

        // 玻璃核心色（浅色模式晶莹冰白，深色模式清透烟晶）
        half3 lightCore = mix(half3(0.86, 0.95, 0.92), half3(1.0, 1.0, 1.0), half(0.45 + topGloss));
        half3 darkCore = mix(half3(0.24, 0.30, 0.38), half3(0.82, 0.92, 0.95), half(0.32 + topGloss * 0.65));
        half3 coreCol = mix(lightCore, darkCore, half(uDark));

        // 浅色白卡片上最外圈叠极细淡薄荷灰描边，即使 15% 透明度也能清晰辨识玻璃水珠轮廓
        float rimContrast = borderRing * (1.0 - uDark) * (0.14 + (1.0 - uOpacity) * 0.12);
        half3 glassRgb = mix(coreCol, prism, half(clamp(borderRing * (0.48 + spec1 * 0.55) + innerBevel * 0.28 + uPressed * 0.18, 0.0, 1.0)));
        glassRgb = clamp(glassRgb + half3(spec1 * borderRing * 0.34) - half3(rimContrast * 0.35), half3(0.0), half3(1.0));

        // 核心透明度严格跟随滑块 uOpacity，同时保留锐利 Fresnel 玻璃亮边
        float bodyAlpha = 0.08 + uOpacity * 0.78;
        float rimAlpha = borderRing * (0.42 + uOpacity * 0.34) + innerBevel * (0.08 + uOpacity * 0.14) + uPressed * 0.08;
        float rawA = clamp(bodyAlpha + rimAlpha * 0.65, 0.16, 0.98);

        half glassA = half(rawA * mask);
        half outA = glassA + half(shadowA) * (half(1.0) - glassA);
        return half4(glassRgb * glassA, outA);
    }
"""
