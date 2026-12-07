package com.adskip.pro.core.vision

/**
 * 单条视觉判据的结构化证据（纯 Kotlin，零 Android 依赖）。
 */
interface PixelEvidence {
    val hit: Boolean
    fun describe(): String
}

internal fun fmt1(v: Float): String = String.format("%.1f", v)
internal fun fmt2(v: Float): String = String.format("%.2f", v)
internal fun fmt4(v: Float): String = String.format("%.4f", v)
internal fun fmtPct(v: Float): String = String.format("%.1f%%", v * 100f)
internal fun hex6(r: Int, g: Int, b: Int): String = String.format("%02X%02X%02X", r, g, b)
