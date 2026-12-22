package com.fieldaudio.analyzer.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin

data class Reading(val freqHz: Double, val db: Float)

/**
 * 光标读数：吸附到光标 ±3 个频点内的局部峰值，并按窗函数的频率响应插值修正频率和幅度，
 * 使不在频点正中的单频读数也准确。不是严格局部极大（噪声区、平坦区）时原样返回光标所在频点。
 *
 * 插值：峰值频点 m 与较大一侧的邻点 m+s 的功率比 R，在 |δ|∈[0, 0.5] 上二分求解
 * W(1-|δ|)² / W(|δ|)² = R（W 为窗的幅度响应，f 以频点为单位）。两个点都在主瓣内，比值单调，
 * 对 Welch 这类主瓣窄的窗也可靠。修正后 db = db[m] + 20·log10(W(0)/W(δ))。
 */
fun peakReadout(s: AvgSpectrum, cursorHz: Double): Reading {
    val last = s.db.size - 1 // = n/2
    val k = (cursorHz / s.binHz).roundToInt().coerceIn(0, last)
    val raw = Reading(k * s.binHz, s.db[k])
    val lo = maxOf(1, k - 3)
    val hi = minOf(last - 1, k + 3)
    if (lo > hi) return raw
    var m = lo
    for (i in lo..hi) if (s.db[i] > s.db[m]) m = i
    val p = s.db
    // 单频正好在两个频点中间时，两个频点的值可能完全相等，所以允许与一侧相等；两侧都相等（平坦）不算峰
    val isPeak = p[m] >= p[m - 1] && p[m] >= p[m + 1] && (p[m] > p[m - 1] || p[m] > p[m + 1])
    if (!isPeak) return raw

    val side = if (p[m + 1] >= p[m - 1]) 1 else -1
    val lnR = (p[m + side] - p[m]) * (Math.log(10.0) / 10) // 线性功率比的自然对数
    val resp = ResponseTable.of(s.window, s.n)
    val w0 = resp.at(0.0)
    // g(d) = ln(W(1-d)²/W(d)²) - lnR，在 d∈[0,0.5] 上单调递增
    var a = 0.0
    var b = 0.5
    repeat(30) {
        val d = (a + b) / 2
        val g = 2 * (Math.log(resp.at(1 - d)) - Math.log(resp.at(d))) - lnR
        if (g < 0) a = d else b = d
    }
    val d = (a + b) / 2
    val freq = (m + side * d) * s.binHz
    val db = p[m] + 20 * log10(w0 / resp.at(d))
    return Reading(freq, db.toFloat())
}

/**
 * 窗幅度响应在 f∈[0, 1] 频点上的查找表（线性插值）。归一化响应对 n 的依赖只有 (f/n)² 量级，
 * 所以长度超过 4096 时按 4096 计算；每种 (窗, 长度) 只算一次并缓存，光标拖动时不再做 O(n) 计算。
 */
private class ResponseTable private constructor(private val v: DoubleArray) {
    fun at(f: Double): Double {
        val x = (f.coerceIn(0.0, 1.0)) * STEPS
        val i = x.toInt().coerceAtMost(STEPS - 1)
        val t = x - i
        return v[i] + (v[i + 1] - v[i]) * t
    }

    companion object {
        private const val STEPS = 512
        private val cache = java.util.concurrent.ConcurrentHashMap<Pair<WindowType, Int>, ResponseTable>()
        fun of(type: WindowType, n: Int): ResponseTable {
            val nEff = minOf(n, 4096)
            return cache.getOrPut(type to nEff) {
                val r = WindowResponse(makeWindow(type, nEff))
                ResponseTable(DoubleArray(STEPS + 1) { r.at(it.toDouble() / STEPS) })
            }
        }
    }
}

/** 窗的幅度响应 |Σ w[i]·e^{-j2πfi/n}|，f 以频点为单位。用旋转相量递推，避免逐点三角函数。 */
private class WindowResponse(private val w: FloatArray) {
    fun at(f: Double): Double {
        val n = w.size
        val step = -2 * PI * f / n
        val cr = cos(step); val ci = sin(step)
        var pr = 1.0; var pi = 0.0
        var sr = 0.0; var si = 0.0
        for (i in 0 until n) {
            sr += w[i] * pr; si += w[i] * pi
            val t = pr * cr - pi * ci
            pi = pr * ci + pi * cr
            pr = t
            if (i and 1023 == 1023) { val mag = hypot(pr, pi); pr /= mag; pi /= mag } // 防止累积误差
        }
        return hypot(sr, si)
    }
}
