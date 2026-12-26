package com.adskip.pro.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

data class LiquidNavItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

/**
 * Apple iOS 26 风格连续平滑液态玻璃悬浮底栏：
 * - Android 13+ 通过 Compose GraphicsLayer + AGSL RuntimeShader 实时折射底栏背后滚动的页面内容（120fps 零截屏开销）：
 *   1) 外层悬浮玻璃胶囊：边缘凸透镜折射、细微 RGB 色散、局部柔和毛玻璃与 135° 双层高光边；
 *   2) 内层连续滑动的液态水滴透镜（Active Lens）：点击切换或按住手指横向滑动时，液态玻璃水滴沿导航栏连续平滑滑行、
 *      按速度产生自然液态拉伸、实时放大折射下方页面并触发清脆触感震动，图标与文字随滑行位置连续渐变高亮；
 * - Android 12 及以下平滑回退至通透双层玻璃胶囊 + 连续滑动高光胶囊指示器。
 */
@Composable
fun LiquidGlassBottomBar(
    items: List<LiquidNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdropLayer: GraphicsLayer,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val latestSelected by rememberUpdatedState(selectedIndex)
    val latestOnSelect by rememberUpdatedState(onSelect)

    var barPosInRoot by remember { mutableStateOf(Offset.Zero) }
    var barSize by remember { mutableStateOf(IntSize.Zero) }
    var isDragging by remember { mutableStateOf(false) }

    val indicatorPos = remember { Animatable(selectedIndex.toFloat()) }
    val pressAnim = remember { Animatable(0f) }
    val stretchAnim = remember { Animatable(0f) }

    val agslShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_GLASS_NAV_AGSL) }.getOrNull()
        } else {
            null
        }
    }
    val snowEngine = remember { BottomBarSnowEngine() }

    // 点击切换 Tab 时：弹簧滑行 + 液态拉伸微脉冲
    LaunchedEffect(selectedIndex, isDragging) {
        if (!isDragging) {
            val dist = abs(selectedIndex.toFloat() - indicatorPos.value)
            if (dist > 0.05f) {
                launch {
                    stretchAnim.animateTo((dist * 0.14f).coerceAtMost(0.28f), tween(110))
                    stretchAnim.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 340f))
                }
            }
            indicatorPos.animateTo(
                targetValue = selectedIndex.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = 380f,
                ),
            )
        }
    }

    val horizontalInsetPx = with(density) { 6.dp.toPx() }
    val verticalInsetPx = with(density) { 6.dp.toPx() }
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = if (isDark) {
        Color.White.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.66f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .shadow(
                    elevation = 16.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.18f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.22f),
                    clip = false,
                )
                .onGloballyPositioned { coords ->
                    barPosInRoot = coords.positionInRoot()
                    barSize = coords.size
                }
                .pointerInput(items.size) {
                    val count = items.size.coerceAtLeast(1)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val totalW = size.width.toFloat().coerceAtLeast(1f)
                        val innerW = (totalW - horizontalInsetPx * 2f).coerceAtLeast(1f)
                        val tabW = innerW / count

                        val downX = down.position.x
                        var dragged = false
                        var lastX = downX
                        var curSelected = latestSelected

                        scope.launch {
                            pressAnim.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 500f))
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val x = change.position.x
                            val dxFromDown = abs(x - downX)
                            val deltaX = x - lastX
                            lastX = x

                            if (!dragged && dxFromDown > 10f) {
                                dragged = true
                                isDragging = true
                            }

                            if (dragged) {
                                change.consume()
                                val frac = ((x - horizontalInsetPx) / tabW - 0.5f).coerceIn(0f, (count - 1).toFloat())
                                val targetStretch = (abs(deltaX) / 24f).coerceIn(0f, 0.34f)
                                scope.launch {
                                    indicatorPos.snapTo(frac)
                                    stretchAnim.snapTo(stretchAnim.value * 0.65f + targetStretch * 0.35f)
                                }
                                val hovered = frac.roundToInt().coerceIn(0, count - 1)
                                if (hovered != curSelected) {
                                    curSelected = hovered
                                    latestOnSelect(hovered)
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                }
                                // 拖拽滑过底部菜单栏时轻轻震起附近积雪，扬起晶莹雪粉
                                val barWidthDp = totalW / density.density
                                snowEngine.disturb(
                                    centerNorm = (x / totalW).coerceIn(0f, 1f),
                                    strength = (abs(deltaX) / 14f).coerceIn(0.25f, 1f),
                                    barWidthDp = barWidthDp,
                                )
                            }
                        }

                        if (!dragged) {
                            val tapped = ((downX - horizontalInsetPx) / tabW).toInt().coerceIn(0, count - 1)
                            // 点击切换 Tab 时也给落点上方来一点柔和雪花惊起互动
                            snowEngine.disturb(
                                centerNorm = (downX / totalW).coerceIn(0f, 1f),
                                strength = 0.65f,
                                barWidthDp = totalW / density.density,
                            )
                            if (tapped != curSelected) {
                                curSelected = tapped
                                latestOnSelect(tapped)
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            }
                        }

                        isDragging = false
                        val settleTarget = curSelected.toFloat()
                        scope.launch {
                            launch {
                                pressAnim.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f))
                            }
                            launch {
                                stretchAnim.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 360f))
                            }
                            indicatorPos.animateTo(
                                targetValue = settleTarget,
                                animationSpec = spring(
                                    dampingRatio = 0.70f,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            )
                        }
                    }
                },
        ) {
            // 1) 实时液态玻璃光学折射层（Android 13+ AGSL RenderEffect 采样背后实时滚动内容）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(CircleShape)
                        .graphicsLayer {
                            val w = barSize.width.toFloat()
                            val h = barSize.height.toFloat()
                            if (w > 1f && h > 1f) {
                                val count = items.size.coerceAtLeast(1)
                                val innerW = (w - horizontalInsetPx * 2f).coerceAtLeast(1f)
                                val tabW = innerW / count
                                val pos = indicatorPos.value.coerceIn(0f, (count - 1).toFloat())
                                val press = pressAnim.value
                                val stretch = stretchAnim.value

                                val indCx = horizontalInsetPx + (pos + 0.5f) * tabW
                                val indCy = h * 0.5f
                                val baseIndHalfW = (tabW * 0.5f - 2f).coerceAtLeast(12f)
                                val baseIndHalfH = (h * 0.5f - verticalInsetPx).coerceAtLeast(12f)
                                val indHalfW = baseIndHalfW * (1f + press * 0.05f + stretch * 0.24f)
                                val indHalfH = baseIndHalfH * (1f + press * 0.06f - stretch * 0.07f)

                                agslShader.setFloatUniform("uSize", w, h)
                                agslShader.setFloatUniform("uIndicator", indCx, indCy, indHalfW, indHalfH)
                                agslShader.setFloatUniform("uPressed", press)
                                agslShader.setFloatUniform("uDarkTheme", if (isDark) 1f else 0f)
                                renderEffect = RenderEffect
                                    .createRuntimeShaderEffect(agslShader, "backdrop")
                                    .asComposeRenderEffect()
                            }
                        }
                        .drawBehind {
                            if (backdropLayer.size.width > 0 && backdropLayer.size.height > 0) {
                                translate(left = -barPosInRoot.x, top = -barPosInRoot.y) {
                                    drawLayer(backdropLayer)
                                }
                            }
                        },
                )
            } else {
                // Android 12 及以下优雅回退：高通透双层玻璃胶囊 + 连续滑行高光水滴指示器
                val fallbackBg = if (isDark) Color(0xCC181B22) else Color(0xDCF4F6FA)
                val fallbackBorder = if (isDark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.85f)
                val pillBrush = if (isDark) {
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.10f)))
                } else {
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.92f), Color.White.copy(alpha = 0.65f)))
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(CircleShape)
                        .background(fallbackBg)
                        .border(1.dp, fallbackBorder, CircleShape)
                        .drawBehind {
                            val count = items.size.coerceAtLeast(1)
                            val innerW = (size.width - horizontalInsetPx * 2f).coerceAtLeast(1f)
                            val tabW = innerW / count
                            val pos = indicatorPos.value.coerceIn(0f, (count - 1).toFloat())
                            val press = pressAnim.value
                            val stretch = stretchAnim.value
                            val indCx = horizontalInsetPx + (pos + 0.5f) * tabW
                            val halfW = (tabW * 0.5f - 2f) * (1f + press * 0.05f + stretch * 0.20f)
                            val halfH = (size.height * 0.5f - verticalInsetPx) * (1f + press * 0.05f)
                            drawRoundRect(
                                brush = pillBrush,
                                topLeft = Offset(indCx - halfW, size.height * 0.5f - halfH),
                                size = Size(halfW * 2f, halfH * 2f),
                                cornerRadius = CornerRadius(halfH, halfH),
                            )
                        },
                )
            }

            // 2) 顶层清晰图标与标签（随液态玻璃透镜连续滑行平滑渐变色与微缩放）
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { idx, item ->
                    val prox = (1f - abs(indicatorPos.value - idx)).coerceIn(0f, 1f)
                    val tint = lerp(inactiveColor, activeColor, prox)
                    val itemScale = 1f + prox * 0.06f + (if (prox > 0.5f) pressAnim.value * 0.04f else 0f)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .graphicsLayer {
                                scaleX = itemScale
                                scaleY = itemScale
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = if (prox > 0.5f) item.selectedIcon else item.unselectedIcon,
                            contentDescription = item.label,
                            tint = tint,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = item.label,
                            color = tint,
                            fontSize = 11.sp,
                            fontWeight = if (prox > 0.5f) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // 圣诞飘雪与底栏顶部积雪叠加层（位于胶囊上方并包裹胶囊肩部，不拦截任何点击/滑动）
        BottomBarSnowOverlay(
            engine = snowEngine,
            barHeight = 64.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .align(Alignment.BottomCenter),
        )
    }
}

/**
 * 连续平滑 Apple 液态玻璃底栏 AGSL 着色器（用于 RenderEffect.createRuntimeShaderEffect）：
 * - 外层悬浮玻璃槽：边缘弧面折射 + 轻微 RGB 色散 + 9-tap 柔和毛玻璃 + 135° 双层高光边；
 * - 内层连续滑动液态水滴透镜（uIndicator）：在底栏之上形成更通透的凸面放大玻璃透镜，
 *   拖拽或点击切换时实时弯折折射底层滚动内容，边缘呈现清脆色散与镜面高光。
 */
private const val LIQUID_GLASS_NAV_AGSL = """
    uniform shader backdrop;
    uniform float2 uSize;
    uniform float4 uIndicator;
    uniform float uPressed;
    uniform float uDarkTheme;

    float sdRoundedBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    half3 boostSaturation(half3 col, float sat) {
        half luma = dot(col, half3(0.299, 0.587, 0.114));
        return clamp(mix(half3(luma), col, half(sat)), half3(0.0), half3(1.0));
    }

    half3 sampleClamped(float2 pt, float blurPx) {
        float2 lo = float2(1.0);
        float2 hi = max(uSize - float2(1.0), float2(2.0));
        float2 base = clamp(pt, lo, hi);
        float2 r = float2(blurPx);
        half3 c = backdrop.eval(base).rgb * half(0.24);
        c += backdrop.eval(clamp(base + float2( r.x,  0.0), lo, hi)).rgb * half(0.11);
        c += backdrop.eval(clamp(base + float2(-r.x,  0.0), lo, hi)).rgb * half(0.11);
        c += backdrop.eval(clamp(base + float2( 0.0,  r.y), lo, hi)).rgb * half(0.11);
        c += backdrop.eval(clamp(base + float2( 0.0, -r.y), lo, hi)).rgb * half(0.11);
        c += backdrop.eval(clamp(base + float2( r.x * 0.72,  r.y * 0.72), lo, hi)).rgb * half(0.08);
        c += backdrop.eval(clamp(base + float2(-r.x * 0.72,  r.y * 0.72), lo, hi)).rgb * half(0.08);
        c += backdrop.eval(clamp(base + float2( r.x * 0.72, -r.y * 0.72), lo, hi)).rgb * half(0.08);
        c += backdrop.eval(clamp(base + float2(-r.x * 0.72, -r.y * 0.72), lo, hi)).rgb * half(0.08);
        return c;
    }

    half4 main(float2 fragCoord) {
        float2 halfSize = uSize * 0.5;
        float dockRadius = halfSize.y;
        float2 pDock = fragCoord - halfSize;

        float distDock = sdRoundedBox(pDock, halfSize, dockRadius);
        float dockMask = 1.0 - smoothstep(-1.0, 0.7, distDock);
        if (dockMask <= 0.002) {
            return half4(0.0);
        }

        // 1) 外层悬浮玻璃底栏光学折射
        float dockDepth = max(0.0, -distDock);
        float dockBezel = dockRadius * 0.56;
        float dockRim = 1.0 - smoothstep(0.0, dockBezel, dockDepth);
        float dockRefract = pow(dockRim, 1.85);

        float eps = 1.2;
        float dgx = sdRoundedBox(pDock + float2(eps, 0.0), halfSize, dockRadius)
                  - sdRoundedBox(pDock - float2(eps, 0.0), halfSize, dockRadius);
        float dgy = sdRoundedBox(pDock + float2(0.0, eps), halfSize, dockRadius)
                  - sdRoundedBox(pDock - float2(0.0, eps), halfSize, dockRadius);
        float2 dockNormal = normalize(float2(dgx, dgy) + float2(1e-5));

        float2 dockDisp = -dockNormal * (dockRefract * dockRadius * 0.36);
        float dockChroma = dockRim * 2.4;
        float dockBlur = mix(6.5, 9.5, dockRim);

        half dr = sampleClamped(fragCoord + dockDisp + dockNormal * dockChroma, dockBlur).r;
        half dg = sampleClamped(fragCoord + dockDisp * 0.94, dockBlur).g;
        half db = sampleClamped(fragCoord + dockDisp * 0.88 - dockNormal * dockChroma, dockBlur).b;
        half3 dockCol = boostSaturation(half3(dr, dg, db), 1.32);

        // 明暗主题自适应底栏玻璃通透色
        half3 lightDockTint = half3(0.96, 0.97, 0.99);
        half3 darkDockTint = half3(0.09, 0.11, 0.15);
        half3 dockTint = mix(lightDockTint, darkDockTint, half(uDarkTheme));
        float dockVeil = mix(0.36, 0.46, uDarkTheme);
        dockCol = mix(dockCol, dockTint, half(dockVeil));

        // 135° 外层玻璃亮边与顶部柔和反光
        float2 light1 = normalize(float2(-0.72, -0.69));
        float2 light2 = normalize(float2(0.72, 0.69));
        float dockSpec1 = pow(max(dot(dockNormal, light1), 0.0), 2.8);
        float dockSpec2 = pow(max(dot(dockNormal, light2), 0.0), 3.6);
        float dockBorder = 1.0 - smoothstep(0.0, 2.4, dockDepth);
        float dockInner = 1.0 - smoothstep(0.0, 8.0, dockDepth);

        float dockTopGloss = smoothstep(0.45, -0.95, pDock.y / max(dockRadius, 1.0)) * mix(0.14, 0.08, uDarkTheme);
        dockCol += half3(dockTopGloss);

        // 浅色主题在最外圈加极淡冷灰边界勾勒立体轮廓，避免白底融边
        float lightEdgeContrast = dockBorder * (1.0 - uDarkTheme) * 0.07;
        dockCol = clamp(dockCol - half3(lightEdgeContrast), half3(0.0), half3(1.0));

        float dockRimLight = dockBorder * (0.26 + dockSpec1 * 0.62 + dockSpec2 * 0.30)
                           + dockInner * (dockSpec1 * 0.18 + dockSpec2 * 0.08);
        dockCol = clamp(dockCol + half3(dockRimLight * mix(0.85, 0.58, uDarkTheme)), half3(0.0), half3(1.0));

        // 2) 内层连续平滑滑动的液态水滴透镜（Active Indicator Liquid Lens）
        float2 pInd = fragCoord - uIndicator.xy;
        float2 indHalf = max(uIndicator.zw, float2(4.0));
        float indR = min(indHalf.x, indHalf.y);
        float distInd = sdRoundedBox(pInd, indHalf, indR);
        float indMask = 1.0 - smoothstep(-1.0, 0.9, distInd);

        // 滑行水滴投射到底栏内的柔和内阴影，增强层次悬浮感
        float indShadowDist = sdRoundedBox(pInd - float2(0.0, 2.5), indHalf, indR);
        float indShadow = exp(-max(indShadowDist, 0.0) * 0.24) * mix(0.09, 0.22, uDarkTheme) * (1.0 - indMask);
        dockCol = clamp(dockCol - half3(indShadow), half3(0.0), half3(1.0));

        half3 finalCol = dockCol;
        if (indMask > 0.002) {
            float indDepth = max(0.0, -distInd);
            float indBezel = indR * 0.68;
            float indRim = 1.0 - smoothstep(0.0, indBezel, indDepth);
            float indRefract = pow(indRim, 1.65);

            float igx = sdRoundedBox(pInd + float2(eps, 0.0), indHalf, indR)
                      - sdRoundedBox(pInd - float2(eps, 0.0), indHalf, indR);
            float igy = sdRoundedBox(pInd + float2(0.0, eps), indHalf, indR)
                      - sdRoundedBox(pInd - float2(0.0, eps), indHalf, indR);
            float2 indNormal = normalize(float2(igx, igy) + float2(1e-5));

            // 凸面液态放大镜折射：中心轻微放大聚焦，边缘强弯折
            float magPull = 0.08 + uPressed * 0.05;
            float2 indDisp = -indNormal * (indRefract * indR * (0.48 + uPressed * 0.14)) - pInd * magPull;
            float indChroma = indRim * (3.4 + uPressed * 1.8);
            float indBlur = mix(2.2, 4.5, indRim);

            half ir = sampleClamped(fragCoord + indDisp + indNormal * indChroma, indBlur).r;
            half ig = sampleClamped(fragCoord + indDisp * 0.94, indBlur).g;
            half ib = sampleClamped(fragCoord + indDisp * 0.88 - indNormal * indChroma, indBlur).b;
            half3 indCol = boostSaturation(half3(ir, ig, ib), 1.48 + uPressed * 0.12);

            // 内层水滴比外层底栏更通透晶莹（明暗模式自适应高光玻璃质感）
            half3 indTint = mix(half3(1.0, 1.0, 1.0), half3(0.24, 0.29, 0.38), half(uDarkTheme));
            float indVeil = mix(0.28, 0.24, uDarkTheme) + uPressed * 0.06;
            indCol = mix(indCol, indTint, half(indVeil));

            float indSpec1 = pow(max(dot(indNormal, light1), 0.0), 2.5);
            float indSpec2 = pow(max(dot(indNormal, light2), 0.0), 3.4);
            float indBorder = 1.0 - smoothstep(0.0, 2.2, indDepth);
            float indInner = 1.0 - smoothstep(0.0, 7.5, indDepth);

            float indTopGloss = smoothstep(0.35, -0.95, pInd.y / max(indR, 1.0)) * mix(0.22, 0.14, uDarkTheme);
            indCol += half3(indTopGloss);

            // 细腻棱镜边光
            half3 prism = mix(half3(1.0, 1.0, 1.0), half3(0.76, 0.96, 1.0), half(indSpec1 * 0.55));
            prism = mix(prism, half3(1.0, 0.92, 0.98), half(indSpec2 * 0.45));
            float indRimLight = (indBorder * (0.34 + indSpec1 * 0.72 + indSpec2 * 0.38)
                              + indInner * (indSpec1 * 0.24 + indSpec2 * 0.12)) * (1.0 + uPressed * 0.35);
            indCol = clamp(indCol + prism * half(indRimLight * mix(0.95, 0.72, uDarkTheme)), half3(0.0), half3(1.0));

            finalCol = mix(dockCol, indCol, half(indMask));
        }

        return half4(finalCol * half(dockMask), half(dockMask));
    }
"""
