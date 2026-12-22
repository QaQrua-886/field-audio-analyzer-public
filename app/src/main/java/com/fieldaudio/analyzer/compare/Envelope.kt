package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlin.math.log10
import kotlin.math.sqrt

/** 包络帧长 / 跳步（秒）。 */
const val ENV_HOP_SEC = 0.005
const val ENV_FLOOR_DB = -160f

/** 时间区间（秒）。 */
data class TimeRange(val startSec: Double, val endSec: Double) {
    val length: Double get() = endSec - startSec
}

/** [startFrame, endFrame) 每 [hopSec] 一帧的 RMS（dBFS），下限 [ENV_FLOOR_DB]。 */
fun envelopeDb(
    src: ChannelSource, startFrame: Long, endFrame: Long, rate: Int,
    hopSec: Double = ENV_HOP_SEC, checkCancel: () -> Unit = {},
): FloatArray {
    // 帧边界按精确时间取整（44.1 kHz 时 5 ms = 220.5 点，不能固定取 220，否则不同采样率的包络时间轴会漂）
    val step = hopSec * rate
    fun edge(i: Long): Long = Math.round(i * step)
    val n = maxOf(0L, ((endFrame - startFrame) / step).toLong()).toInt()
    val out = FloatArray(n)
    val chunk = 256
    val buf = FloatArray((step * chunk).toInt() + 2)
    var i = 0
    while (i < n) {
        checkCancel()
        val m = minOf(chunk, n - i)
        val base = edge(i.toLong())
        val got = src.read(startFrame + base, (edge((i + m).toLong()) - base).toInt(), buf)
        for (k in 0 until m) {
            val a = (edge((i + k).toLong()) - base).toInt(); val b = (edge((i + k + 1).toLong()) - base).toInt()
            var s = 0.0
            for (j in a until b) { val v = if (j < got) buf[j] else 0f; s += v * v }
            val rms = sqrt(s / maxOf(1, b - a))
            out[i + k] = if (rms <= 1e-8) ENV_FLOOR_DB else maxOf(ENV_FLOOR_DB, (20 * log10(rms)).toFloat())
        }
        i += m
    }
    return out
}
