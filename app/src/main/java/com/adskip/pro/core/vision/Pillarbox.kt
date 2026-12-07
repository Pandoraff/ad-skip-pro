package com.adskip.pro.core.vision

/**
 * 横屏容器内竖屏广告素材（pillarbox 模糊填充）视觉判据（吸收自 ad-auto）。
 */
private const val PILLAR_SAMPLE_STEP = 4
private const val PILLAR_BAND_TOP_FRAC = 0.25f
private const val PILLAR_BAND_BOTTOM_FRAC = 0.75f
private const val PILLAR_LEFT_X0 = 0.02f
private const val PILLAR_LEFT_X1 = 0.10f
private const val PILLAR_CENTER_X0 = 0.42f
private const val PILLAR_CENTER_X1 = 0.58f
private const val PILLAR_RIGHT_X0 = 0.90f
private const val PILLAR_RIGHT_X1 = 0.98f
private const val PILLAR_SPREAD_MIN = 3.0f
private const val PILLAR_FILL_MIN = 0.90f
private const val PILLAR_ENERGY_MIN = 4.0f
private const val PILLAR_ROW_FILL_RATIO = 0.35f
private const val PILLAR_BAND_MAX_FRAC = 0.50f
private const val PILLAR_BAND_COL_RATIO = 0.30f
private const val PILLAR_BAND_RUN = 3
private const val PILLAR_SIDE_LUMA_MIN = 24f

data class PillarboxEvidence(
    override val hit: Boolean,
    val centerEnergy: Float,
    val leftEnergy: Float,
    val rightEnergy: Float,
    val spread: Float,
    val fill: Float,
    val bandFrac: Float,
    val meanLumaLeft: Float,
    val meanLumaRight: Float,
    private val failure: String? = null,
) : PixelEvidence {
    override fun describe(): String = failure ?: (
        "C ${fmt2(centerEnergy)} L ${fmt2(leftEnergy)} R ${fmt2(rightEnergy)} " +
            "spread ${fmt2(spread)} fill ${fmt2(fill)} " +
            "band ${fmt2(bandFrac)} mL ${fmt2(meanLumaLeft)} mR ${fmt2(meanLumaRight)}"
        )

    companion object {
        fun failure(reason: String): PillarboxEvidence =
            PillarboxEvidence(false, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, reason)
    }
}

object Pillarbox {
    fun detect(width: Int, height: Int, rows: RowSource): PillarboxEvidence {
        if (width <= 0 || height <= 0) return PillarboxEvidence.failure("截图尺寸异常")
        if (width <= height) return PillarboxEvidence.failure("非横屏")
        val step = PILLAR_SAMPLE_STEP
        val gw = (width + step - 1) / step
        val gl = (width * PILLAR_LEFT_X0).toInt() / step
        val gr = (width * PILLAR_LEFT_X1).toInt() / step
        val gc0 = (width * PILLAR_CENTER_X0).toInt() / step
        val gc1 = (width * PILLAR_CENTER_X1).toInt() / step
        val gr0 = (width * PILLAR_RIGHT_X0).toInt() / step
        val gr1 = (width * PILLAR_RIGHT_X1).toInt() / step
        if (gr <= gl + 1 || gc1 <= gc0 + 1 || gr1 <= gr0 + 1) return PillarboxEvidence.failure("窗口尺寸异常")
        val y0 = (height * PILLAR_BAND_TOP_FRAC).toInt()
        val y1 = (height * PILLAR_BAND_BOTTOM_FRAC).toInt()
        if (y1 - y0 < step * 4) return PillarboxEvidence.failure("条带太窄")

        val row = IntArray(width)
        val lum = IntArray(gw)
        val colE = DoubleArray(gw)
        var sumL = 0.0
        var nL = 0L
        var sumR = 0.0
        var nR = 0L
        var sumLumL = 0.0
        var nLumL = 0L
        var sumLumR = 0.0
        var nLumR = 0L
        val centers = ArrayList<Float>(64)

        var y = y0
        while (y < y1) {
            rows.readRow(y, row)
            for (gx in 0 until gw) {
                val c = row[gx * step]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val lv = (299 * r + 587 * g + 114 * b) / 1000
                lum[gx] = lv
                if (gx > gl && gx < gr) {
                    sumLumL += lv
                    nLumL++
                } else if (gx > gr0 && gx < gr1) {
                    sumLumR += lv
                    nLumR++
                }
            }
            var lSum = 0; var lN = 0
            var cSum = 0; var cN = 0
            var rSum = 0; var rN = 0
            for (gx in 1 until gw) {
                val prev = lum[gx - 1]
                val cur = lum[gx]
                val d = if (cur >= prev) cur - prev else prev - cur
                colE[gx] += d.toDouble()
                if (gx > gl && gx < gr) {
                    lSum += d; lN++
                } else if (gx > gc0 && gx < gc1) {
                    cSum += d; cN++
                } else if (gx > gr0 && gx < gr1) {
                    rSum += d; rN++
                }
            }
            if (lN > 0) { sumL += lSum.toDouble() / lN; nL++ }
            if (rN > 0) { sumR += rSum.toDouble() / rN; nR++ }
            if (cN > 0) centers.add(cSum.toFloat() / cN)
            y += step
        }
        if (centers.isEmpty()) return PillarboxEvidence.failure("条带内无采样")
        centers.sort()
        val ec = centers[centers.size / 2]
        val el = if (nL > 0) (sumL / nL).toFloat() else 0f
        val er = if (nR > 0) (sumR / nR).toFloat() else 0f
        val side = (el + er) / 2f
        val spread = when {
            side > 0.01f -> ec / side
            ec > 0f -> 99f
            else -> 0f
        }
        val mL = if (nLumL > 0) (sumLumL / nLumL).toFloat() else 0f
        val mR = if (nLumR > 0) (sumLumR / nLumR).toFloat() else 0f

        var bandFrac = 1f
        val rowsCount = centers.size
        if (rowsCount > 0 && ec > 0f) {
            val th = (ec * PILLAR_BAND_COL_RATIO).coerceAtLeast(0.5f)
            val lo = gw / 20
            val hi = gw - 1 - lo
            var left = lo
            var i = lo
            while (i + PILLAR_BAND_RUN <= gw / 2) {
                var ok = true
                for (k in 0..PILLAR_BAND_RUN) {
                    if (colE[i + k] / rowsCount < th) { ok = false; break }
                }
                if (ok) { left = i; break }
                i++
            }
            var right = hi
            var j = hi
            while (j - PILLAR_BAND_RUN >= gw / 2) {
                var ok = true
                for (k in 0..PILLAR_BAND_RUN) {
                    if (colE[j - k] / rowsCount < th) { ok = false; break }
                }
                if (ok) { right = j; break }
                j--
            }
            bandFrac = (right - left + 1).toFloat() * step / width
        }
        var filled = 0
        val rowMin = ec * PILLAR_ROW_FILL_RATIO
        for (e in centers) {
            if (e >= rowMin) filled++
        }
        val fill = filled.toFloat() / centers.size
        val hit = ec >= PILLAR_ENERGY_MIN &&
            spread >= PILLAR_SPREAD_MIN &&
            fill >= PILLAR_FILL_MIN &&
            bandFrac <= PILLAR_BAND_MAX_FRAC &&
            mL >= PILLAR_SIDE_LUMA_MIN &&
            mR >= PILLAR_SIDE_LUMA_MIN
        return PillarboxEvidence(
            hit = hit,
            centerEnergy = ec,
            leftEnergy = el,
            rightEnergy = er,
            spread = spread,
            fill = fill,
            bandFrac = bandFrac,
            meanLumaLeft = mL,
            meanLumaRight = mR,
        )
    }
}
