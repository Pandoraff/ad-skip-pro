package com.adskip.pro.core.vision

/**
 * 底部「∧ 上滑继续看短剧」纯黑底 + 居中白字提示栏视觉判据（吸收自 ad-auto）。
 */
private const val HINT_BAR_SAMPLE_STEP = 4
private const val HINT_BAR_ROW_DARK_MIN = 0.75f
private const val HINT_BAR_MIN_HEIGHT_FRAC = 0.04f
private const val HINT_BAR_MAX_HEIGHT_FRAC = 0.14f
private const val HINT_BAR_DARK_MIN = 0.95f
private const val HINT_BAR_BRIGHT_MIN = 0.0006f
private const val HINT_BAR_BRIGHT_MAX = 0.10f
private const val HINT_BAR_TEXT_SPAN_MIN = 0.05f
private const val HINT_BAR_TEXT_SPAN_MAX = 0.55f
private const val HINT_BAR_TEXT_CENTER_MIN = 0.30f
private const val HINT_BAR_TEXT_CENTER_MAX = 0.70f
private const val HINT_BAR_DOMINANT_MIN = 0.65f
private const val HINT_BAR_HISTOGRAM_BUCKETS = 4096

data class HintBarEvidence(
    override val hit: Boolean,
    val bandHeightFrac: Float,
    val darkFrac: Float,
    val brightFrac: Float,
    val textSpanFrac: Float,
    val textCenterFrac: Float,
    val dominantFrac: Float,
    val distinctBuckets: Int,
    private val failure: String? = null,
) : PixelEvidence {
    override fun describe(): String = failure ?: (
        "栏高 ${fmtPct(bandHeightFrac)} 黑 ${fmt2(darkFrac)} 白 ${fmt4(brightFrac)} " +
            "跨度 ${fmt2(textSpanFrac)} 中心 ${fmt2(textCenterFrac)} " +
            "主色 ${fmt2(dominantFrac)}($distinctBuckets 桶)"
        )

    companion object {
        fun failure(reason: String): HintBarEvidence =
            HintBarEvidence(false, 0f, 0f, 0f, 0f, 0f, 0f, 0, reason)
    }
}

object BottomHintBar {
    fun detect(width: Int, height: Int, rows: RowSource): HintBarEvidence {
        if (width <= 0 || height <= 0) return HintBarEvidence.failure("截图尺寸异常")
        val step = HINT_BAR_SAMPLE_STEP
        val row = IntArray(width)
        var cells = 0
        var darkCells = 0
        var brightCells = 0
        var minBx = Int.MAX_VALUE
        var maxBx = -1
        var bandTop = height
        val maxBandPx = (height * HINT_BAR_MAX_HEIGHT_FRAC).toInt()
        var y = height - 1
        while (y >= 0 && height - y <= maxBandPx) {
            rows.readRow(y, row)
            var rowDark = 0
            var rowN = 0
            var rowBright = 0
            var rowMinBx = Int.MAX_VALUE
            var rowMaxBx = -1
            for (x in 0 until width step step) {
                val c = row[x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                rowN++
                if (lum < 70f) {
                    rowDark++
                } else if (lum > 200f) {
                    rowBright++
                    if (x < rowMinBx) rowMinBx = x
                    if (x > rowMaxBx) rowMaxBx = x
                }
            }
            if (rowN == 0 || rowDark.toFloat() / rowN < HINT_BAR_ROW_DARK_MIN) break
            darkCells += rowDark
            brightCells += rowBright
            if (rowMaxBx > rowMinBx) {
                if (rowMinBx < minBx) minBx = rowMinBx
                if (rowMaxBx > maxBx) maxBx = rowMaxBx
            }
            cells += rowN
            bandTop = y
            y -= step
        }
        if (cells == 0) return HintBarEvidence.failure("底部无黑色栏")
        val bandH = height - bandTop
        val hFrac = bandH.toFloat() / height
        val darkFrac = darkCells.toFloat() / cells
        val brightFrac = brightCells.toFloat() / cells
        val span = if (maxBx > minBx) (maxBx - minBx).toFloat() / width else 0f
        val center = if (maxBx > minBx) ((maxBx + minBx) / 2f) / width else 0f

        val buckets = IntArray(HINT_BAR_HISTOGRAM_BUCKETS)
        var darkSamples = 0
        var topBucketCount = 0
        var distinctBuckets = 0
        var yy = bandTop
        while (yy < height) {
            rows.readRow(yy, row)
            for (x in 0 until width step step) {
                val c = row[x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (0.299f * r + 0.587f * g + 0.114f * b >= 70f) continue
                val idx = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                if (buckets[idx] == 0) distinctBuckets++
                val n = ++buckets[idx]
                if (n > topBucketCount) topBucketCount = n
                darkSamples++
            }
            yy += step
        }
        val dominant = if (darkSamples > 0) topBucketCount.toFloat() / darkSamples else 0f
        val hit = hFrac >= HINT_BAR_MIN_HEIGHT_FRAC &&
            hFrac <= HINT_BAR_MAX_HEIGHT_FRAC &&
            darkFrac >= HINT_BAR_DARK_MIN &&
            dominant >= HINT_BAR_DOMINANT_MIN &&
            brightFrac >= HINT_BAR_BRIGHT_MIN &&
            brightFrac <= HINT_BAR_BRIGHT_MAX &&
            span >= HINT_BAR_TEXT_SPAN_MIN &&
            span <= HINT_BAR_TEXT_SPAN_MAX &&
            center >= HINT_BAR_TEXT_CENTER_MIN &&
            center <= HINT_BAR_TEXT_CENTER_MAX
        return HintBarEvidence(
            hit = hit,
            bandHeightFrac = hFrac,
            darkFrac = darkFrac,
            brightFrac = brightFrac,
            textSpanFrac = span,
            textCenterFrac = center,
            dominantFrac = dominant,
            distinctBuckets = distinctBuckets,
        )
    }
}
