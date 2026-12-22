package com.fieldaudio.analyzer.compare

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.exp

/** 差异图（缺陷库 C 的训练输入）：行数固定，最多列数。 */
const val DIFF_IMAGE_ROWS = 128
const val DIFF_IMAGE_MAX_COLS = 1024

/**
 * 固定格式的差异图：[rows] 行频率在 [loHz, hiHz] 上对数均分（行 0 = 低频），列均匀覆盖参照时间 [startSec, endSec]。
 * db[c * rows + r] = NG − 参照（dB），NaN = 没有数据。
 */
class DiffImage(val rows: Int, val cols: Int, val loHz: Double, val hiHz: Double, val startSec: Double, val endSec: Double, val db: FloatArray)

/** 波形差：rmsDb = NG − 参照（未扣金样组容差）；clipDelta = 削波点数之差；后两个为新出现的中断 / 脉冲个数。 */
data class WaveDelta(val rmsDb: Float, val clipDelta: Long, val newDropouts: Int, val newImpulses: Int)

/**
 * 由时频格差值 [d]（db[c * gridRows + r]，频带边界 [edges]）生成 [DiffImage]：
 * 每个输出行取其中心频率所在（或最近）的网格频带；列压缩到不超过 [DIFF_IMAGE_MAX_COLS]，每列取最大绝对差（忽略 NaN）。
 */
fun diffImageOf(gridRows: Int, gridCols: Int, edges: DoubleArray, startSec: Double, endSec: Double, d: FloatArray, maxHz: Double): DiffImage {
    val lo = GRID_MIN_HZ; val hi = maxOf(lo * 1.01, minOf(maxHz, edges[gridRows]))
    val rowBand = IntArray(DIFF_IMAGE_ROWS) { r ->
        val f = exp(ln(lo) + (r + 0.5) / DIFF_IMAGE_ROWS * (ln(hi) - ln(lo)))
        var b = 0
        while (b < gridRows - 1 && edges[b + 1] <= f) b++
        b
    }
    // 按比例等分（不是整数步长）：输出列数正好是 min(gridCols, DIFF_IMAGE_MAX_COLS)
    val oc = minOf(gridCols, DIFF_IMAGE_MAX_COLS)
    val out = FloatArray(oc * DIFF_IMAGE_ROWS)
    for (o in 0 until oc) for (r in 0 until DIFF_IMAGE_ROWS) {
        var best = Float.NaN
        for (c in (o.toLong() * gridCols / oc).toInt() until ((o + 1).toLong() * gridCols / oc).toInt()) {
            val v = d[c * gridRows + rowBand[r]]
            if (!v.isNaN() && (best.isNaN() || abs(v) > abs(best))) best = v
        }
        out[o * DIFF_IMAGE_ROWS + r] = best
    }
    return DiffImage(DIFF_IMAGE_ROWS, oc, lo, hi, startSec, endSec, out)
}
