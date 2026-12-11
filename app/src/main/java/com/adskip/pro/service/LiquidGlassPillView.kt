package com.adskip.pro.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class FanMenuAction(
    val label: String,
    val iconRes: Int,
    val highlighted: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 统一全屏 AGSL 液态玻璃扇形气泡画布（参考 rdev/liquid-glass-react 光学模型）：
 * 1. 所有气泡与水滴分裂过程在同一帧率同步的 AGSL RuntimeShader 中实时渲染：
 *    - 每一帧以真实屏幕坐标采样底层截图，展开/拖拽/收起全程折射连续丝滑，彻底消除结束瞬间的跳变；
 *    - 通过平滑并集（Metaball smin SDF）实现从侧边细条精确中心「水滴分裂」出 4 枚液态玻璃气泡，
 *      收起时再反向液态融合回侧边条；
 * 2. 气泡外区域 100% 透明不模糊，仅气泡及水滴连接颈内部拥有凸透镜折射、RGB 边缘色散、局部柔光与 135° 高光；
 * 3. Touch down 气泡后拖拽手指：
 *    - 仅作用于手指所处的相邻两枚气泡区间，离触点越近越大、越远平滑恢复原尺寸，间隔气泡完全不受影响；
 *    - 设定清晰选中阈值与防抖迟滞，跨入某枚气泡选中阈值时触发一次干脆震动并点亮玻璃高光；
 *    - 松手时若处于某枚气泡选中阈值内则触发对应功能。
 */
class LiquidGlassFanView(
    context: Context,
    private val actions: List<FanMenuAction>,
    private val dockedRight: Boolean,
    private val anchorScreenX: Float,
    private val anchorScreenY: Float,
    private val screenW: Int,
    private val screenH: Int,
    private val onRequestDismiss: () -> Unit,
    private val onCollapseComplete: () -> Unit,
) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private val pillW = dp(96f)
    private val pillH = dp(42f)
    private val pillHalfW = pillW * 0.5f
    private val pillHalfH = pillH * 0.5f
    private val iconSize = dp(17f)
    private val iconTextGap = dp(6f)

    // 选中阈值与防抖回滞（像素）
    private val selectEnterThreshold = dp(6f)
    private val selectExitThreshold = dp(10f)
    private val touchDownCaptureThreshold = dp(14f)
    private val maxDragScale = 1.18f

    // 图标与文字画笔
    private val iconDrawables: List<Drawable?> = actions.map { act ->
        ContextCompat.getDrawable(context, act.iconRes)?.mutate()?.also { d ->
            DrawableCompat.setTint(
                d,
                if (act.highlighted) Color.parseColor("#A7F3D0") else Color.WHITE,
            )
        }
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13.5f, resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
        setShadowLayer(dp(3.5f), 0f, dp(1f), Color.parseColor("#88000000"))
    }
    private val textMetrics = textPaint.fontMetrics

    // AGSL 着色器 & 回退画笔
    private var backdropBitmap: Bitmap? = null
    private var backdropShader: BitmapShader? = null
    private var runtimeShader: RuntimeShader? = null
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }

    // 坐标系与目标弧线排布
    private val overlayScreenLoc = IntArray(2)
    private var lastOverlayOriginX = Int.MIN_VALUE
    private var lastOverlayOriginY = Int.MIN_VALUE
    private var geometryReady = false
    private var anchorX = 0f
    private var anchorY = 0f
    private val targetX = FloatArray(4)
    private val targetY = FloatArray(4)
    private val adaptiveDarkBoost = FloatArray(4) { 0.22f }

    // 实时帧状态（供 AGSL shader 与文字图标绘制共用）
    private var anchorCurX = 0f
    private var anchorCurY = 0f
    private var anchorCurHalfW = 0f
    private var anchorCurHalfH = 0f
    private val curX = FloatArray(4)
    private val curY = FloatArray(4)
    private val curHalfW = FloatArray(4)
    private val curHalfH = FloatArray(4)
    private val curContentAlpha = FloatArray(4)
    private val curContentScale = FloatArray(4) { 1f }
    private var curMergeK = 0f
    private var curGlobalAlpha = 1f
    private val glassBounds = RectF()
    private val fallbackRect = RectF()

    // 动画状态机
    private enum class AnimPhase { EXPANDING, IDLE, COLLAPSING }
    private var animPhase = AnimPhase.EXPANDING
    private var animStartMs = 0L
    private var animFromProgress = 0f
    private var expandProgress = 0f
    private var frameLoopScheduled = false
    private var lastFrameMs = 0L

    // 拖拽缩放与选中态（仅影响相邻两枚气泡区间，间隔气泡严格保持 1.0x）
    private var isDraggingPills = false
    private var selectedIndex = -1
    private val curScale = FloatArray(4) { 1f }
    private val targetScale = FloatArray(4) { 1f }
    private val curSelectWeight = FloatArray(4) { 0f }
    private val targetSelectWeight = FloatArray(4) { 0f }

    private val frameRunnable = Runnable {
        frameLoopScheduled = false
        stepFrame()
    }

    init {
        isHapticFeedbackEnabled = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runtimeShader = runCatching { RuntimeShader(LIQUID_GLASS_FAN_AGSL) }.getOrNull()
        }
    }

    fun bindBackdrop(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        backdropBitmap = bitmap
        backdropShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        if (geometryReady) {
            estimateBackdropLuminance(bitmap)
        }
        invalidate()
    }

    fun startExpandAnimation() {
        animPhase = AnimPhase.EXPANDING
        animStartMs = SystemClock.uptimeMillis()
        animFromProgress = expandProgress
        lastFrameMs = animStartMs
        ensureFrameLoop()
    }

    fun startCollapseAnimation() {
        if (animPhase == AnimPhase.COLLAPSING) return
        isDraggingPills = false
        selectedIndex = -1
        for (i in 0 until 4) {
            targetScale[i] = 1f
            targetSelectWeight[i] = 0f
        }
        animPhase = AnimPhase.COLLAPSING
        animStartMs = SystemClock.uptimeMillis()
        animFromProgress = expandProgress
        lastFrameMs = animStartMs
        ensureFrameLoop()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        frameLoopScheduled = false
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            updateAnchorAndTargets(w, h)
        }
    }

    private fun updateAnchorAndTargets(w: Int, h: Int) {
        getLocationOnScreen(overlayScreenLoc)
        lastOverlayOriginX = overlayScreenLoc[0]
        lastOverlayOriginY = overlayScreenLoc[1]
        anchorX = anchorScreenX - overlayScreenLoc[0]
        anchorY = anchorScreenY - overlayScreenLoc[1]

        // 严格以侧边细条的真实屏幕中心为弧形扇面中心（仅在贴近屏幕极顶/极底时做安全防裁切）
        val safeMarginY = dp(122f)
        val fanCenterY = anchorY.coerceIn(safeMarginY, (h - safeMarginY).coerceAtLeast(safeMarginY))

        // 围绕侧边条中心呈优雅弧形扇面排布，相邻间距充裕便于拖拽缩放
        val edgeInsets = floatArrayOf(dp(20f), dp(48f), dp(48f), dp(20f))
        val offsetsY = floatArrayOf(-dp(90f), -dp(30f), dp(30f), dp(90f))

        for (i in 0 until 4) {
            val inset = edgeInsets[i]
            targetX[i] = if (dockedRight) {
                (w - inset - pillHalfW).coerceAtLeast(pillHalfW + dp(8f))
            } else {
                (inset + pillHalfW).coerceAtMost((w - pillHalfW - dp(8f)).coerceAtLeast(pillHalfW))
            }
            targetY[i] = (fanCenterY + offsetsY[i]).coerceIn(
                pillHalfH + dp(20f),
                (h - pillHalfH - dp(20f)).coerceAtLeast(pillHalfH + dp(20f)),
            )
        }
        geometryReady = true
        backdropBitmap?.let { if (!it.isRecycled) estimateBackdropLuminance(it) }
        recomputeLiveShapes()
    }

    private fun ensureFrameLoop() {
        if (!frameLoopScheduled) {
            frameLoopScheduled = true
            postOnAnimation(frameRunnable)
        }
    }

    private fun stepFrame() {
        val now = SystemClock.uptimeMillis()
        val dtSec = ((now - lastFrameMs).coerceIn(4L, 40L)) / 1000f
        lastFrameMs = now

        var keepRunning = false

        when (animPhase) {
            AnimPhase.EXPANDING -> {
                val elapsed = (now - animStartMs).coerceAtLeast(0L)
                val t = (elapsed.toFloat() / EXPAND_DURATION_MS).coerceIn(0f, 1f)
                expandProgress = lerp(animFromProgress, 1f, t)
                if (t >= 1f) {
                    expandProgress = 1f
                    animPhase = AnimPhase.IDLE
                } else {
                    keepRunning = true
                }
            }

            AnimPhase.COLLAPSING -> {
                val elapsed = (now - animStartMs).coerceAtLeast(0L)
                val t = (elapsed.toFloat() / COLLAPSE_DURATION_MS).coerceIn(0f, 1f)
                expandProgress = lerp(animFromProgress, 0f, t)
                if (t >= 1f) {
                    expandProgress = 0f
                    recomputeLiveShapes()
                    invalidate()
                    onCollapseComplete()
                    return
                } else {
                    keepRunning = true
                }
            }

            AnimPhase.IDLE -> Unit
        }

        // 平滑弹簧插值更新每个气泡的拖拽缩放比例与选中高光权重
        val scaleAlpha = 1f - exp(-22f * dtSec)
        val selAlpha = 1f - exp(-20f * dtSec)
        for (i in 0 until 4) {
            val ds = targetScale[i] - curScale[i]
            if (abs(ds) > 0.0012f) {
                curScale[i] += ds * scaleAlpha
                keepRunning = true
            } else {
                curScale[i] = targetScale[i]
            }

            val dw = targetSelectWeight[i] - curSelectWeight[i]
            if (abs(dw) > 0.004f) {
                curSelectWeight[i] += dw * selAlpha
                keepRunning = true
            } else {
                curSelectWeight[i] = targetSelectWeight[i]
            }
        }

        recomputeLiveShapes()
        invalidate()

        if (keepRunning || isDraggingPills) {
            ensureFrameLoop()
        }
    }

    /** 根据当前展开进度与各气泡实时缩放，计算液态水滴分裂形态与紧致渲染边界 */
    private fun recomputeLiveShapes() {
        if (!geometryReady) return
        val p = expandProgress.coerceIn(0f, 1f)
        val collapsing = animPhase == AnimPhase.COLLAPSING

        // 1) 侧边条源水滴：仅在「展开」初段承接 7dp×44dp 侧边条并微胀消融；
        //    「收起」时不再提前生成独立锚点条，而是由 4 枚气泡直接汇入中心融合成一条 7dp×44dp 液态条，避免提前出现多余一层侧边条
        anchorCurX = anchorX
        anchorCurY = anchorY
        if (!collapsing && p < 0.62f) {
            val swell = smoothstep(0f, 0.18f, p) * (1f - smoothstep(0.18f, 0.60f, p))
            val vanish = 1f - smoothstep(0.18f, 0.60f, p)
            anchorCurHalfW = (dp(3.5f) * vanish + dp(5.8f) * swell).coerceAtLeast(0f)
            anchorCurHalfH = (dp(22.0f) * vanish + dp(12.0f) * swell).coerceAtLeast(0f)
        } else {
            anchorCurHalfW = 0f
            anchorCurHalfH = 0f
        }

        // 2) 水滴分裂/融回表面张力融合半径（钟形曲线：两端 p=0 与 p>=0.80 皆归零，中段拉出柔顺液态颈，收起终点无膨胀重影）
        curMergeK = dp(26f) * smoothstep(0.02f, 0.22f, p) * (1f - smoothstep(0.28f, 0.80f, p))
        curGlobalAlpha = smoothstep(0.0f, 0.06f, p).coerceAtLeast(if (p > 0f) 0.90f else 0f)

        // 3) 4 枚气泡从侧边条精确中心水滴分裂而出 / 收起时反向汇入成单条 7dp×44dp 侧边条
        val delays = floatArrayOf(0.06f, 0.0f, 0.0f, 0.06f)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        if (anchorCurHalfW > 0.3f && anchorCurHalfH > 0.3f) {
            minX = min(minX, anchorCurX - anchorCurHalfW)
            minY = min(minY, anchorCurY - anchorCurHalfH)
            maxX = max(maxX, anchorCurX + anchorCurHalfW)
            maxY = max(maxY, anchorCurY + anchorCurHalfH)
        }

        for (i in 0 until 4) {
            val d = if (collapsing) 0f else delays[i]
            val u = ((p - d) / (1f - d)).coerceIn(0f, 1f)
            val posT = if (collapsing) smoothstep(0f, 1f, u) else dropletOutSpring(u)
            val sizeT = if (collapsing) smoothstep(0f, 1f, u) else easeOutCubic(u)

            // 沿平滑弧线从侧边条中心滑出/汇回
            val dx = targetX[i] - anchorX
            val dy = targetY[i] - anchorY
            val bowX = (if (dockedRight) -dp(10f) else dp(10f)) * (4f * u * (1f - u)) * (if (i == 0 || i == 3) 1f else 0.35f)
            curX[i] = anchorX + dx * posT + bowX
            curY[i] = anchorY + dy * posT

            // 收起终点精确汇合为 7dp×44dp（halfW=3.5dp, halfH=22dp）与真实侧边条无缝交接
            val scale = curScale[i]
            val startHalfH = if (collapsing) dp(22.0f) else dp(11.5f)
            val hw = lerp(dp(3.5f), pillHalfW, sizeT) * scale
            val hh = lerp(startHalfH, pillHalfH, sizeT) * scale
            curHalfW[i] = hw
            curHalfH[i] = hh

            // 图标与文字在水滴初具轮廓后柔滑浮现，避免挤在细条里
            curContentAlpha[i] = smoothstep(0.30f, 0.78f, u)
            curContentScale[i] = lerp(0.68f, 1.0f, easeOutCubic(u)) * scale

            minX = min(minX, curX[i] - hw)
            minY = min(minY, curY[i] - hh)
            maxX = max(maxX, curX[i] + hw)
            maxY = max(maxY, curY[i] + hh)
        }

        val pad = dp(24f) + curMergeK * 0.6f
        glassBounds.set(
            (minX - pad).coerceAtLeast(0f),
            (minY - pad).coerceAtLeast(0f),
            (maxX + pad).coerceAtMost(width.toFloat()),
            (maxY + pad).coerceAtMost(height.toFloat()),
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (animPhase == AnimPhase.COLLAPSING || !geometryReady) return true
        val tx = event.x
        val ty = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val (nearestIdx, minSd) = findClosestPill(tx, ty)
                if (minSd <= touchDownCaptureThreshold && nearestIdx in 0 until actions.size) {
                    isDraggingPills = true
                    updateDragInteraction(tx, ty)
                    ensureFrameLoop()
                } else {
                    onRequestDismiss()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isDraggingPills) {
                    updateDragInteraction(tx, ty)
                    ensureFrameLoop()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDraggingPills) {
                    val triggerIdx = if (event.actionMasked == MotionEvent.ACTION_UP) selectedIndex else -1
                    isDraggingPills = false
                    selectedIndex = -1
                    for (i in 0 until 4) {
                        targetScale[i] = 1f
                        targetSelectWeight[i] = 0f
                    }
                    ensureFrameLoop()
                    if (triggerIdx in actions.indices) {
                        actions[triggerIdx].onClick()
                    }
                }
                return true
            }
        }
        return true
    }

    /**
     * 拖拽交互计算：
     * 1) 相邻区间缩放：将触点投影到 3 段相邻气泡连线 [0-1], [1-2], [2-3] 中最近的一段，
     *    只放大该区间内的两枚相邻气泡（越近越大、越远越小），其余间隔气泡严格为 1.0x；
     * 2) 选中阈值与震动：仅当触点落入气泡选中阈值内时切换选中态，跨入新气泡阈值时触发一次震动。
     */
    private fun updateDragInteraction(tx: Float, ty: Float) {
        // 1) 重置所有目标缩放为 1.0x，保证间隔气泡绝对不受影响
        for (i in 0 until 4) {
            targetScale[i] = 1f
        }

        var bestSeg = 0
        var bestT = 0f
        var bestCorridorOut = Float.POSITIVE_INFINITY
        var bestSegDistSq = Float.POSITIVE_INFINITY

        for (k in 0 until 3) {
            val ax = targetX[k]
            val ay = targetY[k]
            val bx = targetX[k + 1]
            val by = targetY[k + 1]
            val abx = bx - ax
            val aby = by - ay
            val lenSq = (abx * abx + aby * aby).coerceAtLeast(1f)
            val t = (((tx - ax) * abx + (ty - ay) * aby) / lenSq).coerceIn(0f, 1f)
            val px = ax + abx * t
            val py = ay + aby * t
            val dx = abs(tx - px)
            val dy = abs(ty - py)
            val distSq = dx * dx + dy * dy
            if (distSq < bestSegDistSq) {
                bestSegDistSq = distSq
                bestSeg = k
                bestT = t
                val outX = (dx - pillHalfW * 0.88f).coerceAtLeast(0f)
                val outY = (dy - pillHalfH * 0.88f).coerceAtLeast(0f)
                bestCorridorOut = hypot(outX, outY)
            }
        }

        // 仅在手指处于气泡弧形走廊附近时产生相邻气泡之间的渐变缩放；拖远后全部恢复原尺寸
        val lateralFactor = 1f - smoothstep(dp(4f), dp(58f), bestCorridorOut)
        if (lateralFactor > 0.001f) {
            val wA = smoothstep(0f, 1f, 1f - bestT) * lateralFactor
            val wB = smoothstep(0f, 1f, bestT) * lateralFactor
            val gain = maxDragScale - 1f
            targetScale[bestSeg] = 1f + gain * wA
            targetScale[bestSeg + 1] = 1f + gain * wB
        }

        // 2) 选中阈值判定（带轻度回滞防止临界抖动重复震动）
        val sds = FloatArray(4) { i ->
            sdCapsule(tx - targetX[i], ty - targetY[i], pillHalfW, pillHalfH)
        }
        var closestIdx = 0
        var minSd = sds[0]
        for (i in 1 until 4) {
            if (sds[i] < minSd) {
                minSd = sds[i]
                closestIdx = i
            }
        }

        val nextSelected = when {
            closestIdx != selectedIndex && minSd <= selectEnterThreshold -> closestIdx
            selectedIndex in 0..3 && sds[selectedIndex] <= selectExitThreshold -> selectedIndex
            minSd <= selectEnterThreshold -> closestIdx
            else -> -1
        }

        if (nextSelected != selectedIndex) {
            selectedIndex = nextSelected
            if (selectedIndex in 0..3) {
                triggerSelectionHaptic()
            }
        }

        for (i in 0 until 4) {
            targetSelectWeight[i] = if (i == selectedIndex) 1f else 0f
        }
    }

    private fun findClosestPill(tx: Float, ty: Float): Pair<Int, Float> {
        var bestIdx = -1
        var minSd = Float.POSITIVE_INFINITY
        for (i in actions.indices) {
            val sd = sdCapsule(tx - targetX[i], ty - targetY[i], pillHalfW, pillHalfH)
            if (sd < minSd) {
                minSd = sd
                bestIdx = i
            }
        }
        return bestIdx to minSd
    }

    private fun triggerSelectionHaptic() {
        val vibrated = runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                val supportsClick = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    vibrator.areAllEffectsSupported(VibrationEffect.EFFECT_CLICK) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES
                val effect = if (supportsClick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                } else {
                    VibrationEffect.createOneShot(18L, 210)
                }
                // Android 13+ 悬浮窗服务不是顶层 Activity，单参数 vibrate() 默认 USAGE_UNKNOWN 会被系统静默丢弃；
                // 显式使用 USAGE_ALARM 高优先级通道即可稳定触发单次清脆震动
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)
                    vibrator.vibrate(effect, attrs)
                } else {
                    @Suppress("DEPRECATION")
                    val audioAttrs = AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .build()
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(effect, audioAttrs)
                }
                true
            } else {
                false
            }
        }.getOrDefault(false)

        if (!vibrated) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        getLocationOnScreen(overlayScreenLoc)
        if (!geometryReady || overlayScreenLoc[0] != lastOverlayOriginX || overlayScreenLoc[1] != lastOverlayOriginY) {
            updateAnchorAndTargets(width, height)
        }
        if (glassBounds.isEmpty) return

        val bmp = backdropBitmap
        val bmpShader = backdropShader
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            runtimeShader != null && bmp != null && !bmp.isRecycled && bmpShader != null
        ) {
            drawAgslLiquidGlassFan(canvas, bmp, bmpShader)
        } else {
            drawFallbackGlassPills(canvas)
        }

        // 在每枚液态玻璃气泡的实时中心绘制清晰图标与两字标签
        drawPillLabels(canvas)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgslLiquidGlassFan(
        canvas: Canvas,
        bmp: Bitmap,
        bmpShader: BitmapShader,
    ) {
        val shader = runtimeShader ?: return
        getLocationOnScreen(overlayScreenLoc)
        val scaleX = bmp.width.toFloat() / screenW.coerceAtLeast(1)
        val scaleY = bmp.height.toFloat() / screenH.coerceAtLeast(1)

        shader.setInputShader("backdrop", bmpShader)
        shader.setFloatUniform("uOverlayOrigin", overlayScreenLoc[0].toFloat(), overlayScreenLoc[1].toFloat())
        shader.setFloatUniform("uBackdropScale", scaleX, scaleY)
        shader.setFloatUniform("uAnchor", anchorCurX, anchorCurY, anchorCurHalfW, anchorCurHalfH)
        shader.setFloatUniform("uP0", curX[0], curY[0], curHalfW[0], curHalfH[0])
        shader.setFloatUniform("uP1", curX[1], curY[1], curHalfW[1], curHalfH[1])
        shader.setFloatUniform("uP2", curX[2], curY[2], curHalfW[2], curHalfH[2])
        shader.setFloatUniform("uP3", curX[3], curY[3], curHalfW[3], curHalfH[3])
        shader.setFloatUniform(
            "uHighlight",
            if (actions.getOrNull(0)?.highlighted == true) 1f else 0f,
            if (actions.getOrNull(1)?.highlighted == true) 1f else 0f,
            if (actions.getOrNull(2)?.highlighted == true) 1f else 0f,
            if (actions.getOrNull(3)?.highlighted == true) 1f else 0f,
        )
        shader.setFloatUniform(
            "uSelect",
            curSelectWeight[0],
            curSelectWeight[1],
            curSelectWeight[2],
            curSelectWeight[3],
        )
        shader.setFloatUniform(
            "uDarkBoost",
            adaptiveDarkBoost[0],
            adaptiveDarkBoost[1],
            adaptiveDarkBoost[2],
            adaptiveDarkBoost[3],
        )
        shader.setFloatUniform("uMergeK", curMergeK)
        shader.setFloatUniform("uGlobalAlpha", curGlobalAlpha)

        glassPaint.shader = shader
        canvas.drawRect(glassBounds, glassPaint)
    }

    private fun drawFallbackGlassPills(canvas: Canvas) {
        for (i in actions.indices) {
            val hw = curHalfW[i]
            val hh = curHalfH[i]
            if (hw <= 1f || hh <= 1f) continue
            val cx = curX[i]
            val cy = curY[i]
            fallbackRect.set(cx - hw, cy - hh, cx + hw, cy + hh)
            val r = min(hw, hh)
            val highlighted = actions[i].highlighted
            val sel = curSelectWeight[i]
            fallbackFillPaint.shader = LinearGradient(
                fallbackRect.left,
                fallbackRect.top,
                fallbackRect.right,
                fallbackRect.bottom,
                if (highlighted) Color.parseColor("#8810B981") else Color.parseColor("#66FFFFFF"),
                if (highlighted) Color.parseColor("#99064E3B") else Color.parseColor("#881A202C"),
                Shader.TileMode.CLAMP,
            )
            fallbackFillPaint.alpha = (255 * curGlobalAlpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(fallbackRect, r, r, fallbackFillPaint)

            fallbackStrokePaint.color = if (sel > 0.3f) Color.parseColor("#DDFFFFFF") else Color.parseColor("#88FFFFFF")
            canvas.drawRoundRect(fallbackRect, r, r, fallbackStrokePaint)
        }
    }

    private fun drawPillLabels(canvas: Canvas) {
        val textBaselineOffset = -(textMetrics.ascent + textMetrics.descent) * 0.5f
        for (i in actions.indices) {
            val alpha = curContentAlpha[i] * curGlobalAlpha
            if (alpha <= 0.02f) continue
            val act = actions[i]
            val labelWidth = textPaint.measureText(act.label)
            val totalWidth = iconSize + iconTextGap + labelWidth
            val startX = -totalWidth * 0.5f

            val intAlpha = (alpha * 255f).toInt().coerceIn(0, 255)
            val scale = curContentScale[i]

            canvas.save()
            canvas.translate(curX[i], curY[i])
            canvas.scale(scale, scale)

            iconDrawables[i]?.let { drawable ->
                val left = startX.toInt()
                val top = (-iconSize * 0.5f).toInt()
                drawable.setBounds(left, top, (startX + iconSize).toInt(), (iconSize * 0.5f).toInt())
                drawable.alpha = intAlpha
                drawable.draw(canvas)
            }

            textPaint.color = if (act.highlighted) Color.parseColor("#ECFDF5") else Color.WHITE
            textPaint.alpha = intAlpha
            canvas.drawText(act.label, startX + iconSize + iconTextGap, textBaselineOffset, textPaint)

            canvas.restore()
        }
    }

    private fun estimateBackdropLuminance(bmp: Bitmap) {
        if (bmp.isRecycled) return
        val sx = bmp.width.toFloat() / screenW.coerceAtLeast(1)
        val sy = bmp.height.toFloat() / screenH.coerceAtLeast(1)
        for (i in 0 until 4) {
            val cx = ((overlayScreenLoc[0] + targetX[i]) * sx).toInt().coerceIn(0, bmp.width - 1)
            val cy = ((overlayScreenLoc[1] + targetY[i]) * sy).toInt().coerceIn(0, bmp.height - 1)
            var sum = 0f
            var cnt = 0
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val px = (cx + dx * 6).coerceIn(0, bmp.width - 1)
                    val py = (cy + dy * 4).coerceIn(0, bmp.height - 1)
                    val c = bmp.getPixel(px, py)
                    val luma = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
                    sum += luma
                    cnt++
                }
            }
            val avg = if (cnt > 0) sum / cnt else 0.5f
            adaptiveDarkBoost[i] = (0.14f + avg * 0.34f).coerceIn(0.14f, 0.48f)
        }
    }

    private fun sdCapsule(px: Float, py: Float, halfW: Float, halfH: Float): Float {
        val r = min(halfW, halfH)
        val qx = abs(px) - halfW + r
        val qy = abs(py) - halfH + r
        return min(max(qx, qy), 0f) + hypot(max(qx, 0f), max(qy, 0f)) - r
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    /** 丝滑水滴分裂弹性曲线：起势柔和、中段拉丝加速、到位轻微液态回弹（无生硬跳变） */
    private fun dropletOutSpring(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        if (x >= 1f) return 1f
        val base = easeOutCubic(x)
        val overshoot = kotlin.math.sin(x * Math.PI).toFloat() * (1f - x) * 0.11f
        return base + overshoot
    }

    companion object {
        private const val EXPAND_DURATION_MS = 340L
        private const val COLLAPSE_DURATION_MS = 195L

        /**
         * 全屏实时 AGSL 液态玻璃 + Metaball 水滴分裂着色器：
         * - sdScene 使用平滑并集 smin，让侧边条与 4 枚气泡在分裂与收起时呈现真实水滴拉丝与融合；
         * - 每一帧以屏幕实时坐标采样底层画面，动画与拖拽放大全程光学折射零跳变；
         * - 气泡外保持 100% 透明清晰（仅叠加柔和微阴影），气泡内部具备凸透镜弯折、RGB 色散、
         *   局部柔光模糊、1.45× 饱和度增强与 135° 双层镜面高光边。
         */
        private const val LIQUID_GLASS_FAN_AGSL = """
            uniform shader backdrop;
            uniform float2 uOverlayOrigin;
            uniform float2 uBackdropScale;
            uniform float4 uAnchor;
            uniform float4 uP0;
            uniform float4 uP1;
            uniform float4 uP2;
            uniform float4 uP3;
            uniform float4 uHighlight;
            uniform float4 uSelect;
            uniform float4 uDarkBoost;
            uniform float uMergeK;
            uniform float uGlobalAlpha;

            float sdPill(float2 p, float4 box) {
                if (box.z <= 0.25 || box.w <= 0.25) return 1e5;
                float r = min(box.z, box.w);
                float2 q = abs(p - box.xy) - box.zw + float2(r);
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
            }

            float smin(float a, float b, float k) {
                if (k <= 0.05) return min(a, b);
                float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
                return mix(b, a, h) - k * h * (1.0 - h);
            }

            float sdScene(float2 p) {
                float d = sdPill(p, uAnchor);
                d = smin(d, sdPill(p, uP0), uMergeK);
                d = smin(d, sdPill(p, uP1), uMergeK);
                d = smin(d, sdPill(p, uP2), uMergeK);
                d = smin(d, sdPill(p, uP3), uMergeK);
                return d;
            }

            half3 boostSaturation(half3 col, float sat) {
                half luma = dot(col, half3(0.299, 0.587, 0.114));
                return clamp(mix(half3(luma), col, half(sat)), half3(0.0), half3(1.0));
            }

            half3 sampleBlurred(float2 screenPt, float blurPx) {
                float2 base = screenPt * uBackdropScale;
                float2 r = float2(blurPx) * uBackdropScale;
                half3 c = backdrop.eval(base).rgb * half(0.24);
                c += backdrop.eval(base + float2( r.x,  0.0)).rgb * half(0.11);
                c += backdrop.eval(base + float2(-r.x,  0.0)).rgb * half(0.11);
                c += backdrop.eval(base + float2( 0.0,  r.y)).rgb * half(0.11);
                c += backdrop.eval(base + float2( 0.0, -r.y)).rgb * half(0.11);
                c += backdrop.eval(base + float2( r.x * 0.72,  r.y * 0.72)).rgb * half(0.08);
                c += backdrop.eval(base + float2(-r.x * 0.72,  r.y * 0.72)).rgb * half(0.08);
                c += backdrop.eval(base + float2( r.x * 0.72, -r.y * 0.72)).rgb * half(0.08);
                c += backdrop.eval(base + float2(-r.x * 0.72, -r.y * 0.72)).rgb * half(0.08);
                return c;
            }

            half4 main(float2 fragCoord) {
                float dist = sdScene(fragCoord);

                // 外部柔和微阴影（绝不模糊屏幕背景）
                float shadowDist = sdScene(fragCoord - float2(0.0, 5.5));
                float shadowAlpha = exp(-max(shadowDist, 0.0) * 0.145) * 0.22 * uGlobalAlpha;

                float mask = (1.0 - smoothstep(-0.9, 0.85, dist)) * uGlobalAlpha;
                if (mask <= 0.002) {
                    if (shadowAlpha <= 0.004) return half4(0.0);
                    return half4(0.0, 0.0, 0.0, half(shadowAlpha));
                }

                // 各气泡属性平滑混合权重（水滴连接颈处无缝过渡）
                float d0 = sdPill(fragCoord, uP0);
                float d1 = sdPill(fragCoord, uP1);
                float d2 = sdPill(fragCoord, uP2);
                float d3 = sdPill(fragCoord, uP3);
                float w0 = exp(-max(d0, 0.0) * 0.075);
                float w1 = exp(-max(d1, 0.0) * 0.075);
                float w2 = exp(-max(d2, 0.0) * 0.075);
                float w3 = exp(-max(d3, 0.0) * 0.075);
                float wSum = w0 + w1 + w2 + w3 + 1e-4;
                float hl = (w0 * uHighlight.x + w1 * uHighlight.y + w2 * uHighlight.z + w3 * uHighlight.w) / wSum;
                float sel = (w0 * uSelect.x + w1 * uSelect.y + w2 * uSelect.z + w3 * uSelect.w) / wSum;
                float darkB = (w0 * uDarkBoost.x + w1 * uDarkBoost.y + w2 * uDarkBoost.z + w3 * uDarkBoost.w) / wSum;

                float effRadius = max(max(uP0.w, uP1.w), 14.0);
                float edgeDepth = max(0.0, -dist);
                float bezelWidth = effRadius * 0.64;
                float rimFactor = 1.0 - smoothstep(0.0, bezelWidth, edgeDepth);
                float refractPower = pow(rimFactor, 1.80);

                // 基于统一 Metaball 场计算表面法线（水滴分裂颈部同样具备真实弧面折射与高光）
                float eps = 1.25;
                float gx = sdScene(fragCoord + float2(eps, 0.0)) - sdScene(fragCoord - float2(eps, 0.0));
                float gy = sdScene(fragCoord + float2(0.0, eps)) - sdScene(fragCoord - float2(0.0, eps));
                float2 normal = normalize(float2(gx, gy) + float2(1e-5));

                float maxDisplace = effRadius * (0.54 + sel * 0.10);
                float2 baseScreen = uOverlayOrigin + fragCoord;
                float2 dispVec = -normal * (refractPower * maxDisplace);

                // 边缘 RGB 色散 + 内部局部柔光模糊
                float chroma = rimFactor * (3.8 + sel * 1.4);
                float blurAmt = mix(3.0, 6.0, rimFactor);
                half rChan = sampleBlurred(baseScreen + dispVec * 1.0 + normal * chroma, blurAmt).r;
                half gChan = sampleBlurred(baseScreen + dispVec * 0.94, blurAmt).g;
                half bChan = sampleBlurred(baseScreen + dispVec * 0.88 - normal * chroma, blurAmt).b;
                half3 glassCol = half3(rChan, gChan, bChan);

                // Apple 液态玻璃标志性晶莹色彩增强
                glassCol = boostSaturation(glassCol, 1.45 + sel * 0.15);

                // 自适应通透暗玻璃微染色（选中态略提亮呈现触控玻璃通透反馈）
                half3 tint = mix(half3(0.06, 0.08, 0.12), half3(0.04, 0.28, 0.22), half(hl));
                glassCol = mix(glassCol, tint, half(darkB * (1.0 - sel * 0.28)));
                glassCol += half3(sel * 0.09);

                // 135° 双层镜面玻璃亮边 + 顶部柔光受光面
                float2 lightDir1 = normalize(float2(-0.72, -0.69));
                float2 lightDir2 = normalize(float2(0.72, 0.69));
                float spec1 = pow(max(dot(normal, lightDir1), 0.0), 3.0);
                float spec2 = pow(max(dot(normal, lightDir2), 0.0), 4.0);
                float borderRing = 1.0 - smoothstep(0.0, 2.4, edgeDepth);
                float innerGlow = 1.0 - smoothstep(0.0, 8.8, edgeDepth);

                float topGloss = clamp(-normal.y * 0.5 + 0.5, 0.0, 1.0) * (1.0 - rimFactor * 0.35) * 0.14;
                glassCol += half3(topGloss);

                float rimBoost = 1.0 + sel * 0.65;
                float rimLight = (borderRing * (0.28 + spec1 * 0.66 + spec2 * 0.34) + innerGlow * (spec1 * 0.24 + spec2 * 0.11)) * rimBoost;
                half3 rimTint = mix(half3(1.0, 1.0, 1.0), half3(0.55, 0.98, 0.82), half(hl * 0.7));
                glassCol = clamp(glassCol + rimTint * half(rimLight), half3(0.0), half3(1.0));

                half glassA = half(mask);
                half outA = glassA + half(shadowAlpha) * (half(1.0) - glassA);
                return half4(glassCol * glassA, outA);
            }
        """
    }
}


/**
 * 侧边 Apple 液态玻璃细条控件（7dp × 44dp 晶莹立体液态玻璃胶囊）：
 * - Android 13+ 使用 AGSL RuntimeShader 渲染真实 3D 凸面玻璃胶囊：
 *   1) 中心晶莹半透（底层应用画面实时透出，零截屏耗电）；
 *   2) 135° 双层镜面高光亮边 + 内部曲面弯月反光；
 *   3) 边缘微弱青蓝/珠光棱镜色散（Apple Liquid Glass 标志特征）；
 *   4) 柔和浮动接触阴影（在纯白页面与纯黑视频上皆具立体质感）；
 *   5) 按下/拖动时呈现液态水滴微胀弹性与高光增强，松手平滑回弹；
 * - 几何尺寸与 LiquidGlassFanView 的分裂源水滴精确 1:1 对齐。
 */
class LiquidGlassHandleView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private val baseHalfW = dp(3.5f)
    private val baseHalfH = dp(22.0f)
    private val edgeMargin = dp(3.0f)

    private var activeEnabled = true
    private var dockedRight = true
    private var pressedTarget = 0f
    private var pressedCur = 0f
    private var animScheduled = false
    private var lastFrameMs = 0L

    private var runtimeShader: RuntimeShader? = null
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val fallbackRect = RectF()

    private val pressFrameRunnable = Runnable {
        animScheduled = false
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(4L, 40L)) / 1000f
        lastFrameMs = now
        val k = 1f - exp(-24f * dt)
        val diff = pressedTarget - pressedCur
        if (abs(diff) > 0.005f) {
            pressedCur += diff * k
            invalidate()
            schedulePressFrame()
        } else {
            pressedCur = pressedTarget
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runtimeShader = runCatching { RuntimeShader(LIQUID_GLASS_HANDLE_AGSL) }.getOrNull()
        }
    }

    fun setVisualState(enabled: Boolean, dockedRight: Boolean) {
        if (activeEnabled != enabled || this.dockedRight != dockedRight) {
            activeEnabled = enabled
            this.dockedRight = dockedRight
            invalidate()
        }
    }

    fun setPressedVisual(pressed: Boolean) {
        val next = if (pressed) 1f else 0f
        if (pressedTarget != next) {
            pressedTarget = next
            lastFrameMs = SystemClock.uptimeMillis()
            schedulePressFrame()
        }
    }

    /** 返回可视液态玻璃胶囊在本 View 内的精确中心坐标，用于与水滴分裂动画精确对齐 */
    fun capsuleCenterInView(): Pair<Float, Float> {
        val cx = if (dockedRight) {
            (width - edgeMargin - baseHalfW).coerceIn(baseHalfW, width.toFloat().coerceAtLeast(baseHalfW))
        } else {
            (edgeMargin + baseHalfW).coerceAtMost((width - baseHalfW).coerceAtLeast(baseHalfW))
        }
        val cy = height * 0.5f
        return cx to cy
    }

    private fun schedulePressFrame() {
        if (!animScheduled) {
            animScheduled = true
            postOnAnimation(pressFrameRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(pressFrameRunnable)
        animScheduled = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val (cx, cy) = capsuleCenterInView()
        val hw = baseHalfW * (1f + pressedCur * 0.22f)
        val hh = baseHalfH * (1f - pressedCur * 0.04f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && runtimeShader != null) {
            drawAgslHandle(canvas, w, h, cx, cy, hw, hh)
        } else {
            drawFallbackHandle(canvas, cx, cy, hw, hh)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgslHandle(
        canvas: Canvas,
        w: Float,
        h: Float,
        cx: Float,
        cy: Float,
        hw: Float,
        hh: Float,
    ) {
        val shader = runtimeShader ?: return
        shader.setFloatUniform("uCenter", cx, cy)
        shader.setFloatUniform("uHalfSize", hw, hh)
        shader.setFloatUniform("uEnabled", if (activeEnabled) 1f else 0f)
        shader.setFloatUniform("uPressed", pressedCur)
        glassPaint.shader = shader
        canvas.drawRect(0f, 0f, w, h, glassPaint)
    }

    private fun drawFallbackHandle(canvas: Canvas, cx: Float, cy: Float, hw: Float, hh: Float) {
        fallbackRect.set(cx - hw, cy - hh, cx + hw, cy + hh)
        val r = min(hw, hh)
        fallbackFillPaint.shader = LinearGradient(
            fallbackRect.left,
            fallbackRect.top,
            fallbackRect.right,
            fallbackRect.bottom,
            if (activeEnabled) Color.parseColor("#88FFFFFF") else Color.parseColor("#6694A3B8"),
            if (activeEnabled) Color.parseColor("#55CBD5E1") else Color.parseColor("#55475569"),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(fallbackRect, r, r, fallbackFillPaint)
        fallbackStrokePaint.color = if (activeEnabled) Color.parseColor("#CCFFFFFF") else Color.parseColor("#88CBD5E1")
        canvas.drawRoundRect(fallbackRect, r, r, fallbackStrokePaint)
    }

    companion object {
        private const val LIQUID_GLASS_HANDLE_AGSL = """
            uniform float2 uCenter;
            uniform float2 uHalfSize;
            uniform float uEnabled;
            uniform float uPressed;

            float sdCapsule(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + float2(r);
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
            }

            half4 main(float2 fragCoord) {
                float2 p = fragCoord - uCenter;
                float r = min(uHalfSize.x, uHalfSize.y);
                float dist = sdCapsule(p, uHalfSize, r);

                // 柔和浮动接触阴影，保证纯白页面与暗色视频上均具立体悬浮感
                float shadowDist = sdCapsule(p - float2(0.0, 2.5), uHalfSize, r);
                float shadowA = exp(-max(shadowDist, 0.0) * 0.28) * 0.28;

                float mask = 1.0 - smoothstep(-0.85, 0.85, dist);
                if (mask <= 0.002) {
                    if (shadowA <= 0.004) return half4(0.0);
                    return half4(0.0, 0.0, 0.0, half(shadowA));
                }

                float edgeDepth = max(0.0, -dist);
                float eps = 0.85;
                float gx = sdCapsule(p + float2(eps, 0.0), uHalfSize, r) - sdCapsule(p - float2(eps, 0.0), uHalfSize, r);
                float gy = sdCapsule(p + float2(0.0, eps), uHalfSize, r) - sdCapsule(p - float2(0.0, eps), uHalfSize, r);
                float2 normal = normalize(float2(gx, gy) + float2(1e-5));

                // 135° 双层镜面高光（与展开后的液态玻璃气泡光源方向完全一致）
                float2 lightDir1 = normalize(float2(-0.72, -0.69));
                float2 lightDir2 = normalize(float2(0.72, 0.69));
                float spec1 = pow(max(dot(normal, lightDir1), 0.0), 2.3);
                float spec2 = pow(max(dot(normal, lightDir2), 0.0), 3.1);

                float borderRing = 1.0 - smoothstep(0.0, 2.2, edgeDepth);
                float innerBevel = 1.0 - smoothstep(0.0, max(r * 0.92, 4.0), edgeDepth);

                // 立体玻璃棒内部弯月高光条（模拟曲面水滴受光面）
                float nx = p.x / max(uHalfSize.x, 1.0);
                float ny = p.y / max(uHalfSize.y, 1.0);
                float meniscus = exp(-pow((nx + 0.32) * 2.5, 2.0)) * smoothstep(0.92, -0.88, ny) * 0.45;

                // 微妙 Apple 液态玻璃边缘棱镜色散（左上冷青折射 + 右下珠光反射）
                half3 prismCol = mix(half3(0.96, 0.98, 1.0), half3(0.68, 0.96, 1.0), half(spec1 * 0.68));
                prismCol = mix(prismCol, half3(1.0, 0.90, 0.98), half(spec2 * 0.56));

                // 启用态：晶莹冰透玻璃；暂停态：低饱和烟熏雾面玻璃
                half3 activeCore = mix(half3(0.16, 0.22, 0.30), half3(0.92, 0.97, 1.0), half(0.46 + meniscus));
                half3 pausedCore = mix(half3(0.18, 0.22, 0.28), half3(0.56, 0.64, 0.74), half(0.40 + meniscus * 0.6));
                half3 coreRgb = mix(pausedCore, activeCore, half(uEnabled));

                float specAmt = borderRing * (0.40 + spec1 * 0.72 + spec2 * 0.44)
                              + innerBevel * (spec1 * 0.30 + spec2 * 0.16)
                              + meniscus
                              + uPressed * 0.22;
                half3 glassRgb = clamp(
                    mix(coreRgb, prismCol, half(clamp(specAmt, 0.0, 1.0))) + half3(spec1 * borderRing * 0.36),
                    half3(0.0),
                    half3(1.0)
                );

                // 中心晶莹半透（底层画面实时透出），边缘 Fresnel 高光实亮
                float baseA = mix(0.24, 0.30, uEnabled);
                float rawA = clamp(
                    baseA + borderRing * (0.48 + spec1 * 0.24 + spec2 * 0.16)
                          + innerBevel * 0.15
                          + meniscus * 0.24
                          + uPressed * 0.14,
                    0.0,
                    0.96
                );

                half glassA = half(rawA * mask);
                half outA = glassA + half(shadowA) * (half(1.0) - glassA);
                return half4(glassRgb * glassA, outA);
            }
        """
    }
}
