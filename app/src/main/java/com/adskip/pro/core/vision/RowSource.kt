package com.adskip.pro.core.vision

/**
 * 只读逐行像素源：将像素统计算法与 android.graphics.Bitmap 解耦，便于单测和内存控制。
 */
fun interface RowSource {
    fun readRow(y: Int, out: IntArray)
}

fun rowSourceOf(pixels: IntArray, width: Int): RowSource = RowSource { y, out ->
    System.arraycopy(pixels, y * width, out, 0, width)
}
