package com.adskip.pro.core.vision

/**
 * 横屏实心橙色按钮（形态 A 宽条 / 形态 B 右下角 CTA）视觉判据（吸收自 ad-auto）。
 */
private const val ORANGE_SAMPLE_STEP = 4
private const val ORANGE_FILL_MIN = 0.80f
private const val ORANGE_MIN_WIDTH_FRAC = 0.25f
private const val ORANGE_MIN_HEIGHT_PX = 20
private const val ORANGE_MAX_HEIGHT_FRAC = 0.30f
private const val ORANGE_MIN_ASPECT = 2.5f
private const val ORANGE_MIN_CENTER_Y_FRAC = 0.30f

private const val ORANGE_CTA_FILL_MIN = 0.75f
private const val ORANGE_CTA_MIN_WIDTH_FRAC = 0.05f
private const val ORANGE_CTA_MAX_WIDTH_FRAC = 0.20f
private const val ORANGE_CTA_MIN_HEIGHT_FRAC = 0.03f
private const val ORANGE_CTA_MAX_HEIGHT_FRAC = 0.15f
private const val ORANGE_CTA_MIN_CENTER_X_FRAC = 0.75f
private const val ORANGE_CTA_MIN_CENTER_Y_FRAC = 0.80f
private const val ORANGE_MIN_CELLS = 4

private const val ORANGE_RECT_SPAN_FRAC = 0.80f
private const val ORANGE_RECT_ROW_COVER_MIN = 0.90f
private const val ORANGE_RECT_COL_COVER_MIN = 0.88f

private fun isBarShape(
    fill: Float, bw: Int, bh: Int, aspect: Float, centerYFrac: Float, w: Int, h: Int,
): Boolean = fill >= ORANGE_FILL_MIN &&
    bw >= w * ORANGE_MIN_WIDTH_FRAC &&
    bh >= ORANGE_MIN_HEIGHT_PX &&
    bh <= h * ORANGE_MAX_HEIGHT_FRAC &&
    aspect >= ORANGE_MIN_ASPECT &&
    centerYFrac >= ORANGE_MIN_CENTER_Y_FRAC

private fun isCtaShape(
    fill: Float, bw: Int, bh: Int, centerXFrac: Float, centerYFrac: Float, w: Int, h: Int,
): Boolean = fill >= ORANGE_CTA_FILL_MIN &&
    bw >= w * ORANGE_CTA_MIN_WIDTH_FRAC &&
    bw <= w * ORANGE_CTA_MAX_WIDTH_FRAC &&
    bh >= h * ORANGE_CTA_MIN_HEIGHT_FRAC &&
    bh <= h * ORANGE_CTA_MAX_HEIGHT_FRAC &&
    centerXFrac >= ORANGE_CTA_MIN_CENTER_X_FRAC &&
    centerYFrac >= ORANGE_CTA_MIN_CENTER_Y_FRAC

data class OrangeBlock(
    val sizeCells: Int,
    val widthPx: Int,
    val heightPx: Int,
    val fill: Float,
    val aspect: Float,
    val centerXFrac: Float,
    val centerYFrac: Float,
    val rowCover: Float,
    val colCover: Float,
) {
    val isRectangular: Boolean
        get() = rowCover >= ORANGE_RECT_ROW_COVER_MIN && colCover >= ORANGE_RECT_COL_COVER_MIN

    fun describe(): String =
        "块 ${widthPx}x$heightPx 填充 ${fmt2(fill)} 长宽比 ${fmt1(aspect)} " +
            "中心(${fmt2(centerXFrac)},${fmt2(centerYFrac)}) 行跨 ${fmt2(rowCover)} 列跨 ${fmt2(colCover)}"
}

data class OrangeEvidence(
    override val hit: Boolean,
    val ratioPct: Float,
    val barBlock: OrangeBlock?,
    val ctaBlock: OrangeBlock?,
    val bestBlock: OrangeBlock?,
    private val failure: String? = null,
) : PixelEvidence {
    override fun describe(): String = when {
        failure != null -> failure
        bestBlock == null -> "橙色 ${fmt2(ratioPct)}% 无连通块"
        barBlock != null -> "橙色 ${fmt2(ratioPct)}% 宽条 ${barBlock.describe()}"
        ctaBlock != null -> "橙色 ${fmt2(ratioPct)}% 右下角CTA ${ctaBlock.describe()}"
        else -> "橙色 ${fmt2(ratioPct)}% 最大 ${bestBlock.describe()}"
    }

    companion object {
        fun failure(reason: String): OrangeEvidence =
            OrangeEvidence(false, 0f, null, null, null, reason)
    }
}

object OrangeButton {
    fun detect(width: Int, height: Int, rows: RowSource): OrangeEvidence {
        if (width <= 0 || height <= 0) return OrangeEvidence.failure("截图尺寸异常")
        val step = ORANGE_SAMPLE_STEP
        val gw = (width + step - 1) / step
        val gh = (height + step - 1) / step
        val totalCells = gw * gh
        val grid = BooleanArray(totalCells)
        val row = IntArray(width)
        val accR = IntArray(gw)
        val accG = IntArray(gw)
        val accB = IntArray(gw)
        val accN = IntArray(gw)
        var orangeCells = 0
        var gy = 0
        for (y in 0 until height) {
            rows.readRow(y, row)
            for (gx in 0 until gw) {
                val xs = gx * step
                val xe = if (xs + step < width) xs + step else width
                var sr = 0
                var sg = 0
                var sb = 0
                for (x in xs until xe) {
                    val c = row[x]
                    sr += (c shr 16) and 0xFF
                    sg += (c shr 8) and 0xFF
                    sb += c and 0xFF
                }
                accR[gx] += sr
                accG[gx] += sg
                accB[gx] += sb
                accN[gx] += xe - xs
            }
            if ((y + 1) % step == 0 || y == height - 1) {
                val base = gy * gw
                for (gx in 0 until gw) {
                    val n = accN[gx]
                    if (n > 0) {
                        val r = accR[gx] / n
                        val g = accG[gx] / n
                        val b = accB[gx] / n
                        if (isOrange(r, g, b)) {
                            grid[base + gx] = true
                            orangeCells++
                        }
                    }
                    accR[gx] = 0
                    accG[gx] = 0
                    accB[gx] = 0
                    accN[gx] = 0
                }
                gy++
            }
        }
        val ratioPct = if (totalCells == 0) 0f else orangeCells * 100f / totalCells
        var bestSize = 0
        var bestBlock: OrangeBlock? = null
        var barBlock: OrangeBlock? = null
        var ctaBlock: OrangeBlock? = null

        if (orangeCells > 0) {
            val visited = BooleanArray(totalCells)
            val stack = IntArray(orangeCells)
            val comp = IntArray(orangeCells)
            val rowLo = IntArray(gh)
            val rowHi = IntArray(gh)
            val colLo = IntArray(gw)
            val colHi = IntArray(gw)
            val rowStamp = IntArray(gh) { -1 }
            val colStamp = IntArray(gw) { -1 }
            var compId = 0

            for (start in 0 until totalCells) {
                if (!grid[start] || visited[start]) continue
                var sp = 0
                stack[sp++] = start
                visited[start] = true
                var size = 0
                var x0 = Int.MAX_VALUE
                var y0 = Int.MAX_VALUE
                var x1 = -1
                var y1 = -1
                while (sp > 0) {
                    val idx = stack[--sp]
                    comp[size++] = idx
                    val cx = idx % gw
                    val cy = idx / gw
                    if (cx < x0) x0 = cx
                    if (cx > x1) x1 = cx
                    if (cy < y0) y0 = cy
                    if (cy > y1) y1 = cy
                    if (cx > 0 && grid[idx - 1] && !visited[idx - 1]) {
                        visited[idx - 1] = true
                        stack[sp++] = idx - 1
                    }
                    if (cx < gw - 1 && grid[idx + 1] && !visited[idx + 1]) {
                        visited[idx + 1] = true
                        stack[sp++] = idx + 1
                    }
                    if (cy > 0 && grid[idx - gw] && !visited[idx - gw]) {
                        visited[idx - gw] = true
                        stack[sp++] = idx - gw
                    }
                    if (cy < gh - 1 && grid[idx + gw] && !visited[idx + gw]) {
                        visited[idx + gw] = true
                        stack[sp++] = idx + gw
                    }
                }
                if (size < ORANGE_MIN_CELLS) continue
                val bw = (x1 - x0 + 1) * step
                val bh = (y1 - y0 + 1) * step
                val fill = size.toFloat() / ((x1 - x0 + 1) * (y1 - y0 + 1))
                val aspect = bw.toFloat() / bh.toFloat().coerceAtLeast(1f)
                val centerYFrac = ((y0 + y1) / 2f * step) / height
                val centerXFrac = ((x0 + x1) / 2f * step) / width

                compId++
                for (i in 0 until size) {
                    val idx = comp[i]
                    val cx = idx % gw
                    val cy = idx / gw
                    if (rowStamp[cy] != compId) {
                        rowStamp[cy] = compId
                        rowLo[cy] = cx
                        rowHi[cy] = cx
                    } else {
                        if (cx < rowLo[cy]) rowLo[cy] = cx
                        if (cx > rowHi[cy]) rowHi[cy] = cx
                    }
                    if (colStamp[cx] != compId) {
                        colStamp[cx] = compId
                        colLo[cx] = cy
                        colHi[cx] = cy
                    } else {
                        if (cy < colLo[cx]) colLo[cx] = cy
                        if (cy > colHi[cx]) colHi[cx] = cy
                    }
                }
                val rowSpanNeed = ((x1 - x0 + 1) * ORANGE_RECT_SPAN_FRAC).toInt()
                val colSpanNeed = ((y1 - y0 + 1) * ORANGE_RECT_SPAN_FRAC).toInt()
                var rowsTotal = 0
                var rowsOk = 0
                for (cy in y0..y1) {
                    if (rowStamp[cy] != compId) continue
                    rowsTotal++
                    if (rowHi[cy] - rowLo[cy] + 1 >= rowSpanNeed) rowsOk++
                }
                var colsTotal = 0
                var colsOk = 0
                for (cx in x0..x1) {
                    if (colStamp[cx] != compId) continue
                    colsTotal++
                    if (colHi[cx] - colLo[cx] + 1 >= colSpanNeed) colsOk++
                }
                val rowCover = if (rowsTotal == 0) 0f else rowsOk.toFloat() / rowsTotal
                val colCover = if (colsTotal == 0) 0f else colsOk.toFloat() / colsTotal
                val block = OrangeBlock(
                    sizeCells = size,
                    widthPx = bw,
                    heightPx = bh,
                    fill = fill,
                    aspect = aspect,
                    centerXFrac = centerXFrac,
                    centerYFrac = centerYFrac,
                    rowCover = rowCover,
                    colCover = colCover,
                )
                if (size > bestSize) {
                    bestSize = size
                    bestBlock = block
                }
                if (block.isRectangular && isBarShape(fill, bw, bh, aspect, centerYFrac, width, height)) {
                    if (barBlock == null) barBlock = block
                }
                if (block.isRectangular && isCtaShape(fill, bw, bh, centerXFrac, centerYFrac, width, height)) {
                    if (ctaBlock == null) ctaBlock = block
                }
            }
        }
        return OrangeEvidence(
            hit = barBlock != null || ctaBlock != null,
            ratioPct = ratioPct,
            barBlock = barBlock,
            ctaBlock = ctaBlock,
            bestBlock = bestBlock,
        )
    }

    private fun isOrange(r: Int, g: Int, b: Int): Boolean =
        r >= 140 && g in 40..200 && b <= 110 && r - b >= 70 && r >= g && g >= b
}
