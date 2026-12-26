package com.adskip.pro.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 底部液态玻璃菜单栏圣诞飘雪与真实积雪层：
 * - 纯展示层（不拦截任何触摸事件），以 60–120fps `withFrameNanos` 物理模拟雪花飘落；
 * - 准确贴合胶囊底栏（CircleShape）顶部曲线（含左右半圆弧肩部），维护 48 槽位积雪高度场与坡度松弛；
 * - 点击或横向拖拽液态玻璃指示器时，滑过处的积雪会被轻轻震起，化作晶莹雪雾粒子飞散后再慢慢落回堆积。
 */
internal class BottomBarSnowEngine(
    private val binCount: Int = 48,
    private val flakeCount: Int = 44,
    private val maxPuffs: Int = 36,
) {
    class Snowflake(
        var xNorm: Float,
        var yDp: Float,
        var speedDp: Float,
        var radiusDp: Float,
        var swayAmpDp: Float,
        var swayFreq: Float,
        var phase: Float,
        var alpha: Float,
        var depositDp: Float,
    )

    class PuffParticle(
        var active: Boolean = false,
        var xNorm: Float = 0f,
        var yDp: Float = 0f,
        var vxNorm: Float = 0f,
        var vyDp: Float = 0f,
        var radiusDp: Float = 1.6f,
        var life: Float = 0f,
        var maxLife: Float = 0.65f,
    )

    private val rng = Random(20261225)
    val snowBinsDp = FloatArray(binCount)
    val flakes = Array(flakeCount) { spawnFlake(initial = true) }
    val puffs = Array(maxPuffs) { PuffParticle() }
    private val scratchBins = FloatArray(binCount)
    private var lastPuffAt = 0f
    var elapsedSec = 0f
        private set

    /** 预留给胶囊上方的飘雪高度（dp） */
    var skyHeightDp: Float = 136f
        private set

    /** 胶囊圆弧半径（dp，等于底栏高度的一半） */
    var barRadiusDp: Float = 32f
        private set

    private fun spawnFlake(initial: Boolean): Snowflake {
        val depth = rng.nextFloat() // 0 = 远景小雪, 1 = 近景大雪
        return Snowflake(
            xNorm = rng.nextFloat(),
            yDp = if (initial) -rng.nextFloat() * skyHeightDp else -skyHeightDp - rng.nextFloat() * 18f,
            speedDp = 24f + depth * 32f + rng.nextFloat() * 10f,
            radiusDp = 1.35f + depth * 2.1f,
            swayAmpDp = 4f + rng.nextFloat() * 9f,
            swayFreq = 0.9f + rng.nextFloat() * 1.4f,
            phase = rng.nextFloat() * (2f * PI.toFloat()),
            alpha = 0.58f + depth * 0.40f,
            depositDp = 0.52f + depth * 0.42f,
        )
    }

    /** 计算归一化横坐标 u∈[0,1] 处的胶囊上表面 Y 偏移（相对底栏顶边，单位 dp，>=0） */
    fun capsuleSurfaceOffsetDp(u: Float, barWidthDp: Float, radiusDp: Float): Float {
        if (barWidthDp <= 1f || radiusDp <= 0.1f) return 0f
        val r = min(radiusDp, barWidthDp * 0.48f)
        val x = u.coerceIn(0f, 1f) * barWidthDp
        return when {
            x < r -> {
                val dx = r - x
                r - sqrt(max(0f, r * r - dx * dx))
            }
            x > barWidthDp - r -> {
                val dx = x - (barWidthDp - r)
                r - sqrt(max(0f, r * r - dx * dx))
            }
            else -> 0f
        }
    }

    /** 两端渐薄包络，防止积雪在胶囊最外侧垂壁上显得悬空 */
    private fun maxSnowAt(u: Float): Float {
        val edge = min(u, 1f - u)
        val ramp = (edge / 0.14f).coerceIn(0f, 1f)
        val shoulder = sqrt(ramp)
        // 中间形成柔和饱满的双峰自然起伏上限（7.5dp..10.5dp）
        val wave = 0.92f + 0.16f * sin(u * 3.14159f * 2.6f + 0.7f)
        return (10.0f * shoulder * wave).coerceAtLeast(0f)
    }

    fun disturb(centerNorm: Float, strength: Float, barWidthDp: Float) {
        if (strength <= 0.05f || barWidthDp <= 1f) return
        val s = strength.coerceIn(0f, 1f)
        val centerIdx = (centerNorm.coerceIn(0f, 1f) * (binCount - 1)).toInt()
        val radiusBins = 5
        for (i in max(0, centerIdx - radiusBins)..min(binCount - 1, centerIdx + radiusBins)) {
            val d = abs(i - centerIdx).toFloat() / (radiusBins + 1f)
            val falloff = (1f - d * d) * s
            val displaced = snowBinsDp[i] * (0.14f * falloff)
            if (displaced > 0.02f) {
                snowBinsDp[i] = max(0f, snowBinsDp[i] - displaced)
            }
        }
        if (elapsedSec - lastPuffAt > 0.035f) {
            lastPuffAt = elapsedSec
            var spawned = 0
            val want = (2 + (s * 4f).toInt()).coerceAtMost(6)
            for (p in puffs) {
                if (spawned >= want) break
                if (!p.active) {
                    val u = (centerNorm + (rng.nextFloat() - 0.5f) * 0.16f).coerceIn(0.06f, 0.94f)
                    val idx = (u * (binCount - 1)).toInt().coerceIn(0, binCount - 1)
                    val surfY = capsuleSurfaceOffsetDp(u, barWidthDp, barRadiusDp) - snowBinsDp[idx]
                    p.active = true
                    p.xNorm = u
                    p.yDp = surfY
                    p.vxNorm = (rng.nextFloat() - 0.5f) * (0.18f + s * 0.22f)
                    p.vyDp = -(26f + rng.nextFloat() * 34f) * (0.5f + s * 0.7f)
                    p.radiusDp = 1.2f + rng.nextFloat() * 1.9f
                    p.life = 0f
                    p.maxLife = 0.42f + rng.nextFloat() * 0.36f
                    spawned++
                }
            }
        }
    }

    fun step(dtSec: Float, barWidthDp: Float, radiusDp: Float) {
        val dt = dtSec.coerceIn(0.001f, 0.045f)
        elapsedSec += dt
        barRadiusDp = radiusDp

        // 1) 更新飘落雪花 & 碰撞积雪
        for (i in flakes.indices) {
            val f = flakes[i]
            f.yDp += f.speedDp * dt
            val swayOffsetDp = sin(elapsedSec * f.swayFreq + f.phase) * f.swayAmpDp
            val visualU = (f.xNorm + swayOffsetDp / max(barWidthDp, 1f)).coerceIn(0.02f, 0.98f)
            val binIdx = (visualU * (binCount - 1)).toInt().coerceIn(0, binCount - 1)
            val surfY = capsuleSurfaceOffsetDp(visualU, barWidthDp, radiusDp)
            val hitY = surfY - snowBinsDp[binIdx]

            if (f.yDp >= hitY) {
                // 在落点附近按柔和钟形核堆积
                val capHere = maxSnowAt(visualU)
                if (capHere > 0.2f) {
                    val scale = ((capHere - snowBinsDp[binIdx]) / max(capHere, 0.1f)).coerceIn(0.18f, 1f)
                    val amt = f.depositDp * scale
                    addSnowGaussian(binIdx, amt)
                }
                flakes[i] = spawnFlake(initial = false)
            } else if (f.yDp > radiusDp + 8f) {
                flakes[i] = spawnFlake(initial = false)
            }
        }

        // 2) 更新被手指滑散的雪雾粒子
        for (p in puffs) {
            if (!p.active) continue
            p.life += dt
            if (p.life >= p.maxLife) {
                p.active = false
                continue
            }
            p.vyDp += 118f * dt
            p.xNorm = (p.xNorm + p.vxNorm * dt).coerceIn(0.02f, 0.98f)
            p.yDp += p.vyDp * dt
        }

        // 3) 温和坡度松弛扩散：保持雪堆蓬松圆润，绝无锯齿尖刺
        val relax = (dt * 2.4f).coerceIn(0f, 0.16f)
        for (i in 0 until binCount) {
            val l = if (i > 0) snowBinsDp[i - 1] else 0f
            val r = if (i < binCount - 1) snowBinsDp[i + 1] else 0f
            val cur = snowBinsDp[i]
            val avg = (l + r) * 0.5f
            val diffused = cur + (avg - cur) * relax
            val cap = maxSnowAt(i.toFloat() / (binCount - 1))
            scratchBins[i] = diffused.coerceIn(0f, cap)
        }
        // 最左右端点贴合胶囊弧边归零
        scratchBins[0] = 0f
        scratchBins[binCount - 1] = 0f
        scratchBins.copyInto(snowBinsDp)
    }

    private fun addSnowGaussian(centerIdx: Int, amountDp: Float) {
        val weights = floatArrayOf(0.10f, 0.24f, 0.42f, 0.24f, 0.10f)
        for (k in -2..2) {
            val idx = centerIdx + k
            if (idx in 1 until binCount - 1) {
                val u = idx.toFloat() / (binCount - 1)
                val cap = maxSnowAt(u)
                snowBinsDp[idx] = min(cap, snowBinsDp[idx] + amountDp * weights[k + 2])
            }
        }
    }
}

/**
 * 绘制在液态玻璃底栏上沿与上方区域的飘雪 + 积雪画布（零触摸拦截）。
 * `barHeight` 对应底部胶囊真实高度，`barWidthPx` 对应底栏实际宽度。
 */
@Composable
internal fun BottomBarSnowOverlay(
    engine: BottomBarSnowEngine,
    barHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    var frameTick by remember { mutableLongStateOf(0L) }

    val stateHolder = remember { SnowTickState() }

    LaunchedEffect(engine) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = (nanos - lastNanos) / 1_000_000_000f
                    stateHolder.pendingDt += dt.coerceIn(0f, 0.045f)
                    frameTick = nanos
                }
                lastNanos = nanos
            }
        }
    }

    val snowBodyTop = Color.White
    val snowBodyBottom = if (isDark) Color(0xFFD7E8FA) else Color(0xFFE7F1FC)
    val snowShadow = if (isDark) Color.Black.copy(alpha = 0.28f) else Color(0xFF7D95B2).copy(alpha = 0.22f)
    val snowRim = if (isDark) Color.White.copy(alpha = 0.45f) else Color(0xFFB6CCE3).copy(alpha = 0.56f)
    val flakeTint = if (isDark) Color.White else Color(0xFFDCEBFF)

    Canvas(modifier = modifier.fillMaxSize()) {
        // 显式读取 frameTick 建立 Compose 快照依赖，保证每帧顺畅推进
        val curTick = frameTick
        if (curTick == 0L && engine.elapsedSec == 0f) {
            // 首帧初始化即可
        }

        val density = this.density
        val barHPx = barHeight.toPx()
        val barRadiusPx = barHPx * 0.5f
        val barRadiusDp = barRadiusPx / density
        val barWidthPx = size.width
        val barWidthDp = barWidthPx / density
        val barTopPx = size.height - barHPx

        val dt = stateHolder.pendingDt
        if (dt > 0f && barWidthDp > 10f) {
            engine.step(dt, barWidthDp, barRadiusDp)
            stateHolder.pendingDt = 0f
        }

        // 1) 先画积雪投影与饱满积雪主体（顺着胶囊上表面与左右圆弧自然包裹）
        val bins = engine.snowBinsDp
        val n = bins.size
        val stepX = barWidthPx / (n - 1)
        val maxSnowDp = bins.maxOrNull() ?: 0f

        if (maxSnowDp > 0.25f) {
            val snowPath = Path()
            val crestPath = Path()
            val shadowPath = Path()

            val firstY = barTopPx + engine.capsuleSurfaceOffsetDp(0f, barWidthDp, barRadiusDp) * density
            snowPath.moveTo(0f, firstY)
            crestPath.moveTo(0f, firstY)
            shadowPath.moveTo(0f, firstY + 2.6.dp.toPx())

            for (i in 1 until n) {
                val uPrev = (i - 1).toFloat() / (n - 1)
                val uCur = i.toFloat() / (n - 1)
                val xPrev = (i - 1) * stepX
                val xCur = i * stepX
                val basePrev = barTopPx + engine.capsuleSurfaceOffsetDp(uPrev, barWidthDp, barRadiusDp) * density
                val baseCur = barTopPx + engine.capsuleSurfaceOffsetDp(uCur, barWidthDp, barRadiusDp) * density
                val yPrev = basePrev - bins[i - 1] * density
                val yCur = baseCur - bins[i] * density
                val cx = (xPrev + xCur) * 0.5f

                snowPath.cubicTo(cx, yPrev, cx, yCur, xCur, yCur)
                crestPath.cubicTo(cx, yPrev, cx, yCur, xCur, yCur)
                shadowPath.cubicTo(cx, basePrev + 2.6.dp.toPx(), cx, baseCur + 2.6.dp.toPx(), xCur, baseCur + 2.6.dp.toPx())
            }

            // 沿着胶囊上表面右 → 左闭合底边（稍微盖过胶囊边框 2.4dp，让积雪真实“骑”在玻璃上）
            val overlapPx = 2.4.dp.toPx()
            for (i in n - 1 downTo 0) {
                val u = i.toFloat() / (n - 1)
                val x = i * stepX
                val yBottom = barTopPx + engine.capsuleSurfaceOffsetDp(u, barWidthDp, barRadiusDp) * density + overlapPx
                snowPath.lineTo(x, yBottom)
            }
            snowPath.close()

            val shadowFade = (maxSnowDp / 3.0f).coerceIn(0f, 1f)
            // 柔和接触阴影（开放曲线，无折返重影）
            drawPath(
                path = shadowPath,
                color = snowShadow.copy(alpha = snowShadow.alpha * shadowFade),
                style = Stroke(width = 3.4.dp.toPx(), cap = StrokeCap.Round),
            )

            // 积雪奶油渐变主体
            drawPath(
                path = snowPath,
                brush = Brush.verticalGradient(
                    colors = listOf(snowBodyTop, snowBodyBottom),
                    startY = barTopPx - 11.dp.toPx(),
                    endY = barTopPx + 18.dp.toPx(),
                ),
            )

            // 细腻轮廓描边（浅色米白背景下也能一眼看出软乎乎的雪边）
            drawPath(
                path = crestPath,
                color = snowRim,
                style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round),
            )

            // 几颗沿着雪脊轻闪的微小冰晶反光
            val shimmerIndices = intArrayOf(9, 19, 28, 37)
            for (idx in shimmerIndices) {
                if (bins[idx] < 1.8f) continue
                val u = idx.toFloat() / (n - 1)
                val sx = idx * stepX
                val sy = barTopPx + (engine.capsuleSurfaceOffsetDp(u, barWidthDp, barRadiusDp) - bins[idx] * 0.58f) * density
                val twinkle = (0.25f + 0.75f * abs(sin(engine.elapsedSec * 2.2f + idx * 1.7f))).pow(2f)
                drawCircle(
                    color = Color.White.copy(alpha = twinkle * 0.92f),
                    radius = (1.1f + twinkle * 0.7f).dp.toPx(),
                    center = Offset(sx, sy),
                )
            }
        }

        // 2) 画飘落的雪花（上方淡入 + 柔和浅蓝微晕保证浅色底也清晰可爱）
        val skyPx = engine.skyHeightDp * density
        val fadeZonePx = 38.dp.toPx()
        for (f in engine.flakes) {
            val swayPx = sin(engine.elapsedSec * f.swayFreq + f.phase) * f.swayAmpDp * density
            val cx = (f.xNorm * barWidthPx + swayPx).coerceIn(2f, barWidthPx - 2f)
            val cy = barTopPx + f.yDp * density
            val distFromTop = cy - (barTopPx - skyPx)
            if (distFromTop < 0f || cy > size.height - barRadiusPx * 0.5f) continue
            val fadeIn = (distFromTop / fadeZonePx).coerceIn(0f, 1f)
            val a = (f.alpha * fadeIn).coerceIn(0f, 1f)
            val rPx = f.radiusDp * density

            // 柔和冰蓝光晕（浅色底衬托白色雪花轮廓）
            drawCircle(
                color = flakeTint.copy(alpha = a * if (isDark) 0.25f else 0.75f),
                radius = rPx * 1.48f,
                center = Offset(cx, cy),
            )
            // 纯白雪花核心
            drawCircle(
                color = Color.White.copy(alpha = a),
                radius = rPx,
                center = Offset(cx, cy),
            )
        }

        // 3) 画互动飞散的小雪雾粒子
        for (p in engine.puffs) {
            if (!p.active) continue
            val t = (p.life / p.maxLife).coerceIn(0f, 1f)
            val a = (1f - t) * 0.95f
            val px = p.xNorm * barWidthPx
            val py = barTopPx + p.yDp * density
            val rPx = p.radiusDp * density * (1f - t * 0.4f)
            drawCircle(
                color = Color.White.copy(alpha = a),
                radius = rPx,
                center = Offset(px, py),
            )
        }
    }
}

private class SnowTickState {
    var pendingDt: Float = 0f
}
