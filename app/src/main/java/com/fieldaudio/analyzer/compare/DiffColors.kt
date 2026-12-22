package com.fieldaudio.analyzer.compare

import kotlin.math.abs

/** 差异图：|差| 达到此值（dB）为满色。 */
const val DIFF_FULL_DB = 30f
/** 差异图：|差| 低于此值（dB）不上色。 */
const val DIFF_SHOW_DB = 6f

/**
 * 差异图像素（ARGB，行优先，每格一个像素；列 = x，图片第 0 行 = 最高频）。
 * NG 高用 [hiArgb]、NG 低用 [loArgb]，透明度 0.25 + 0.75 × 强度；差异不足 [DIFF_SHOW_DB] 用 [bgArgb]。手机和电脑共用。
 */
fun diffMapArgb(m: DiffMap, hiArgb: Int, loArgb: Int, bgArgb: Int): IntArray {
    val px = IntArray(m.cols * m.rows)
    for (c in 0 until m.cols) for (r in 0 until m.rows) {
        val v = m[c, r]
        val a = ((abs(v) - DIFF_SHOW_DB) / (DIFF_FULL_DB - DIFF_SHOW_DB)).coerceIn(0f, 1f)
        px[(m.rows - 1 - r) * m.cols + c] =
            if (!(a > 0f)) bgArgb else (((0.25f + 0.75f * a) * 255f + 0.5f).toInt() shl 24) or ((if (v > 0) hiArgb else loArgb) and 0xFFFFFF)
    }
    return px
}

/** 频率 [hz] 在差异图里的行位置（0..行数，小数；频带边界 [edgesHz] 内按对数插值）。手机和电脑共用。 */
fun diffRowOfHz(edgesHz: DoubleArray, hz: Double): Double {
    val e = edgesHz
    val i = e.indexOfFirst { it >= hz }.let { if (it < 0) e.size - 1 else it }
    if (i == 0) return 0.0
    // 对数坐标下 0 Hz 没有位置：边界和频率都按不低于 1 Hz 算，避免 ln(0) 得到 NaN
    val a = kotlin.math.ln(e[i - 1].coerceAtLeast(1.0)); val b = kotlin.math.ln(e[i].coerceAtLeast(1.0))
    val x = kotlin.math.ln(hz.coerceAtLeast(1.0))
    return (i - 1) + if (b <= a) 1.0 else ((x - a) / (b - a)).coerceIn(0.0, 1.0)
}
