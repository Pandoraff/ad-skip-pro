package com.adskip.pro.service

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi

/**
 * Apple 液态玻璃胶囊气泡控件（移植自 https://github.com/rdev/liquid-glass-react 光学模型）：
 * - Android 13+ 使用 AGSL GPU RuntimeShader 对气泡内部底层画面执行：
 *   1) 胶囊 SDF 边缘凸透镜折射位移（只扭曲边缘弧面，中心保持清晰通透）；
 *   2) 边缘 RGB 色散（Chromatic Aberration，红绿蓝三通道差异折射）；
 *   3) 气泡内部局部柔光模糊 + 1.45× 色彩饱和度增强（不模糊气泡外的屏幕）；
 *   4) 135° 双层镜面高光玻璃边 + 顶光微弱折射高光；
 * - Android 12 及以下或无截图时平滑回退到高通透双层玻璃材质。
 */
class LiquidGlassPillView(
    context: Context,
    labelText: String,
    iconRes: Int,
    private val highlighted: Boolean = false,
    private val screenW: Int,
    private val screenH: Int,
) : FrameLayout(context) {

    private var backdropBitmap: Bitmap? = null
    private var backdropShader: BitmapShader? = null
    private var runtimeShader: RuntimeShader? = null
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rectF = RectF()
    private val screenLoc = IntArray(2)
    private var adaptiveDarkBoost = 0.22f

    private val iconView: ImageView
    private val labelView: TextView

    init {
        setWillNotDraw(false)
        clipToOutline = true
        elevation = dp(10).toFloat()
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS

        // 默认回退透明玻璃底色（截图到达前或旧版系统使用）
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (highlighted) {
                intArrayOf(Color.parseColor("#6610B981"), Color.parseColor("#77064E3B"))
            } else {
                intArrayOf(Color.parseColor("#4DFFFFFF"), Color.parseColor("#661A202C"))
            },
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), Color.parseColor("#88FFFFFF"))
        }

        val contentRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        iconView = ImageView(context).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(
                if (highlighted) Color.parseColor("#A7F3D0") else Color.WHITE,
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        labelView = TextView(context).apply {
            text = labelText
            setTextColor(if (highlighted) Color.parseColor("#ECFDF5") else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), Color.parseColor("#88000000"))
            setPadding(dp(6), 0, 0, 0)
        }
        contentRow.addView(iconView, LinearLayout.LayoutParams(dp(17), dp(17)))
        contentRow.addView(labelView)
        addView(
            contentRow,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runtimeShader = runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull()
        }
    }

    /** 绑定底层实时画面，激活真液态玻璃折射 + 色散 + 局部毛玻璃 */
    fun bindBackdrop(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        backdropBitmap = bitmap
        backdropShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        background = null
        // 根据气泡下方区域的平均亮度自适应微调暗玻璃对比度，保证浅色网页/深色壁纸上文字都清晰通透
        post {
            estimateBackdropLuminance(bitmap)
            invalidate()
        }
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                animate().scaleX(0.94f).scaleY(0.94f).setDuration(90L).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) {
            super.onDraw(canvas)
            return
        }

        val bmp = backdropBitmap
        val bmpShader = backdropShader
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            runtimeShader != null && bmp != null && !bmp.isRecycled && bmpShader != null
        ) {
            drawAgslLiquidGlass(canvas, w, h, bmp, bmpShader)
        } else {
            super.onDraw(canvas)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgslLiquidGlass(
        canvas: Canvas,
        w: Float,
        h: Float,
        bmp: Bitmap,
        bmpShader: BitmapShader,
    ) {
        val shader = runtimeShader ?: return
        getLocationOnScreen(screenLoc)
        val scaleX = bmp.width.toFloat() / screenW.coerceAtLeast(1)
        val scaleY = bmp.height.toFloat() / screenH.coerceAtLeast(1)

        shader.setInputShader("backdrop", bmpShader)
        shader.setFloatUniform("uSize", w, h)
        shader.setFloatUniform("uOrigin", screenLoc[0].toFloat(), screenLoc[1].toFloat())
        shader.setFloatUniform("uBackdropScale", scaleX, scaleY)
        shader.setFloatUniform("uDarkBoost", adaptiveDarkBoost)
        shader.setFloatUniform("uHighlighted", if (highlighted) 1f else 0f)

        glassPaint.shader = shader
        rectF.set(0f, 0f, w, h)
        canvas.drawRoundRect(rectF, h / 2f, h / 2f, glassPaint)
    }

    private fun estimateBackdropLuminance(bmp: Bitmap) {
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        getLocationOnScreen(screenLoc)
        val sx = bmp.width.toFloat() / screenW.coerceAtLeast(1)
        val sy = bmp.height.toFloat() / screenH.coerceAtLeast(1)
        val cx = ((screenLoc[0] + width * 0.5f) * sx).toInt().coerceIn(0, bmp.width - 1)
        val cy = ((screenLoc[1] + height * 0.5f) * sy).toInt().coerceIn(0, bmp.height - 1)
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
        // 底层越亮（如白底 App），略微加深通透暗玻璃度，确保白字图标始终清晰可读；深色壁纸保持晶莹通透
        adaptiveDarkBoost = (0.14f + avg * 0.34f).coerceIn(0.14f, 0.48f)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        /**
         * AGSL Liquid Glass Shader（核心公式移植自 rdev/liquid-glass-react）：
         * - sdCapsule: 胶囊符号距离场，精确界定玻璃曲面与边缘折射区；
         * - 折射透镜: 边缘呈凸面玻璃折射位移，中心保持轻微放大与通透；
         * - 色散: R / G / B 通道沿法线方向施加细微色散偏移，仅作用于玻璃边缘斜角；
         * - 局部柔光模糊 + 1.45× 饱和度增强；
         * - 135° 双层高光镜面边 + 顶部柔光内折射。
         */
        private const val LIQUID_GLASS_AGSL = """
            uniform shader backdrop;
            uniform float2 uSize;
            uniform float2 uOrigin;
            uniform float2 uBackdropScale;
            uniform float uDarkBoost;
            uniform float uHighlighted;

            float sdRoundedBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + float2(r);
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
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
                float2 halfSize = uSize * 0.5;
                float radius = halfSize.y;
                float2 p = fragCoord - halfSize;

                float dist = sdRoundedBox(p, halfSize, radius);
                // 胶囊外部完全透明（绝不模糊屏幕背景）
                float mask = 1.0 - smoothstep(-1.0, 0.6, dist);
                if (mask <= 0.001) {
                    return half4(0.0);
                }

                // 距离边缘的深度（0 在边界，正值向内）
                float edgeDepth = max(0.0, -dist);
                float bezelWidth = radius * 0.62;
                float rimFactor = 1.0 - smoothstep(0.0, bezelWidth, edgeDepth);
                // 边缘曲率强度（模拟凸面液态玻璃透镜的非线性弯折）
                float refractPower = pow(rimFactor, 1.85);

                // 计算指向胶囊边缘的法线方向
                float eps = 1.0;
                float gx = sdRoundedBox(p + float2(eps, 0.0), halfSize, radius) - sdRoundedBox(p - float2(eps, 0.0), halfSize, radius);
                float gy = sdRoundedBox(p + float2(0.0, eps), halfSize, radius) - sdRoundedBox(p - float2(0.0, eps), halfSize, radius);
                float2 normal = normalize(float2(gx, gy) + float2(1e-5));

                // 液态玻璃位移：中心轻微向内聚光，边缘强弯折
                float maxDisplace = radius * 0.52;
                float2 baseScreen = uOrigin + fragCoord;
                float2 dispVec = -normal * (refractPower * maxDisplace) - (p / max(radius, 1.0)) * 2.2;

                // 边缘 RGB 色散（红/绿/蓝折射率微小差异）
                float chroma = rimFactor * 3.8;
                float blurAmt = mix(3.2, 6.2, rimFactor);
                half rChan = sampleBlurred(baseScreen + dispVec * 1.0 + normal * chroma, blurAmt).r;
                half gChan = sampleBlurred(baseScreen + dispVec * 0.94, blurAmt).g;
                half bChan = sampleBlurred(baseScreen + dispVec * 0.88 - normal * chroma, blurAmt).b;
                half3 glassCol = half3(rChan, gChan, bChan);

                // 苹果液态玻璃标志性的晶莹高饱和度（1.45x）
                glassCol = boostSaturation(glassCol, 1.45);

                // 轻微通透玻璃染色（深色背景晶莹剔透，白底页面略增通透暗灰保证文字可读）
                half3 tint = mix(half3(0.06, 0.08, 0.12), half3(0.04, 0.28, 0.22), half(uHighlighted));
                glassCol = mix(glassCol, tint, half(uDarkBoost));

                // 135° 方向性玻璃镜面高光（模拟液态玻璃边缘焦散光斑）
                float2 lightDir1 = normalize(float2(-0.72, -0.69));
                float2 lightDir2 = normalize(float2(0.72, 0.69));
                float spec1 = pow(max(dot(normal, lightDir1), 0.0), 3.0);
                float spec2 = pow(max(dot(normal, lightDir2), 0.0), 4.0);
                float borderRing = 1.0 - smoothstep(0.0, 2.4, edgeDepth);
                float innerGlow = 1.0 - smoothstep(0.0, 8.5, edgeDepth);

                // 顶部环境柔和反光（类似液态水滴顶部受光面）
                float topGloss = smoothstep(0.4, -0.95, p.y / max(radius, 1.0)) * 0.16;
                glassCol += half3(topGloss);

                // 叠加 135° 双层玻璃亮边 + 细微边缘棱镜高光
                float rimLight = borderRing * (0.28 + spec1 * 0.65 + spec2 * 0.32) + innerGlow * (spec1 * 0.22 + spec2 * 0.10);
                half3 rimTint = mix(half3(1.0, 1.0, 1.0), half3(0.55, 0.98, 0.82), half(uHighlighted * 0.7));
                glassCol = clamp(glassCol + rimTint * half(rimLight), half3(0.0), half3(1.0));

                return half4(glassCol * half(mask), half(mask));
            }
        """
    }
}
