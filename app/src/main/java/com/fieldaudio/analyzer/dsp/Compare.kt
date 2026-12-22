package com.fieldaudio.analyzer.dsp

/**
 * A/B 对比曲线：横轴取 A 的频点，B 按频率线性插值到同一频率（不重采样）。
 * 横轴上限为两者奈奎斯特频率的较小值；采样率不同时 [rateMismatch] = true。
 */
class DiffCurve(
    val freqHz: DoubleArray,
    val a: FloatArray,
    val b: FloatArray,
    val diff: FloatArray,
    val maxFreqHz: Double,
    val rateMismatch: Boolean,
)

fun diffCurve(a: AvgSpectrum, b: AvgSpectrum): DiffCurve {
    val nyqA = a.binHz * (a.db.size - 1)
    val nyqB = b.binHz * (b.db.size - 1)
    val maxF = minOf(nyqA, nyqB)
    val count = minOf(a.db.size, (maxF / a.binHz + 1e-9).toInt() + 1)
    val freq = DoubleArray(count) { it * a.binHz }
    val av = a.db.copyOf(count)
    val bv = FloatArray(count) { interp(b, freq[it]) }
    val diff = FloatArray(count) { av[it] - bv[it] }
    return DiffCurve(freq, av, bv, diff, maxF, rateMismatch = Math.abs(nyqA - nyqB) > 1e-6)
}

/** 谱在频率 [hz] 处的 dB 值（相邻频点线性插值）。 */
fun interp(s: AvgSpectrum, hz: Double): Float {
    val x = hz / s.binHz
    val i = x.toInt().coerceIn(0, s.db.size - 1)
    if (i >= s.db.size - 1) return s.db.last()
    val t = (x - i).toFloat()
    return s.db[i] + (s.db[i + 1] - s.db[i]) * t
}
