package com.fieldaudio.analyzer.dsp

import kotlin.math.log10
import kotlin.math.roundToLong

/** 单声道样本来源（已应用增益修改）。返回实际读到的帧数。 */
fun interface ChannelSource {
    fun read(startFrame: Long, count: Int, out: FloatArray): Int
}

/** 平均谱。db[k] 对应频率 k·binHz，满幅正弦 = 0 dBFS。 */
class AvgSpectrum(val db: FloatArray, val binHz: Double, val frames: Int, val n: Int, val window: WindowType)

internal const val POWER_FLOOR = 1e-20
internal const val DB_FLOOR = -200f

/** 每个 bin 的幅度² 修正系数：A_k = 2|X_k|/Σw（k=0 与 k=n/2 不乘 2）。 */
internal fun amplitudeScale(window: FloatArray): FloatArray {
    val n = window.size
    val sum = window.sumOf { it.toDouble() }
    val s = (4.0 / (sum * sum)).toFloat()
    return FloatArray(n / 2 + 1) { if (it == 0 || it == n / 2) s / 4 else s }
}

internal fun powerToDb(p: Double): Float = if (p <= POWER_FLOOR) DB_FLOOR else (10 * log10(p)).toFloat()

/**
 * [start, end) 帧范围的 Welch 平均谱：分帧（重叠 [overlap]）加窗做 FFT，按幅度² 平均。
 * 选区短于 n 时补零算 1 帧。[checkCancel] 每帧调用一次，供协程取消。
 */
fun averagedSpectrum(
    src: ChannelSource, start: Long, end: Long, sampleRate: Int, n: Int, window: WindowType,
    overlap: Double = 0.5, checkCancel: () -> Unit = {},
): AvgSpectrum {
    require(end >= start) { "选区无效" }
    val len = end - start
    val hop = maxOf(1L, (n * (1 - overlap)).roundToLong())
    val frames = if (len <= n) 1L else 1 + (len - n) / hop
    require(frames <= Int.MAX_VALUE) { "帧数过多" }

    val win = makeWindow(window, n)
    val scale = amplitudeScale(win)
    val fft = RealFft(n)
    val buf = FloatArray(n)
    val pow = FloatArray(n / 2 + 1)
    val acc = DoubleArray(n / 2 + 1)
    for (f in 0 until frames) {
        checkCancel()
        val pos = start + f * hop
        val want = minOf(n.toLong(), end - pos).toInt()
        val got = if (want > 0) src.read(pos, want, buf) else 0
        buf.fill(0f, maxOf(0, got), n)
        for (i in 0 until n) buf[i] *= win[i]
        fft.magnitudeSquared(buf, pow)
        for (k in acc.indices) acc[k] += pow[k] * scale[k].toDouble()
    }
    val db = FloatArray(acc.size) { powerToDb(acc[it] / frames) }
    return AvgSpectrum(db, sampleRate.toDouble() / n, frames.toInt(), n, window)
}
