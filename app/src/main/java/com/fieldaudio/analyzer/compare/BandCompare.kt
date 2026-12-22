package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.interp
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

/** 比较用频带：20–250 Hz 每 10 Hz 一段（50/60 Hz 及谐波能单独看到），250 Hz 以上 1/3 倍频程，到 [maxHz] 为止。 */
fun compareBands(maxHz: Double): List<Pair<Double, Double>> {
    val out = ArrayList<Pair<Double, Double>>()
    var f = 20.0
    while (f < 250.0 && f < maxHz) { out += f to minOf(f + 10, maxHz); f += 10 }
    val q = 2.0.pow(1.0 / 3)
    while (f < maxHz - 1e-9) { out += f to minOf(f * q, maxHz); f *= q }
    return out
}

data class BandRange(val loHz: Double, val hiHz: Double, val lo: Float, val hi: Float)

data class BandDiff(val loHz: Double, val hiHz: Double, val deltaDb: Float)

data class NewPeak(val hz: Double, val ngDb: Float, val refDb: Float)

/** 频带内功率平均（dB）；没有频点中心落在带内时取最近频点。 */
fun bandLevel(s: AvgSpectrum, lo: Double, hi: Double): Float {
    val a = kotlin.math.ceil(lo / s.binHz).toInt(); val b = kotlin.math.ceil(hi / s.binHz).toInt() - 1
    val k0 = a.coerceIn(0, s.db.size - 1); val k1 = b.coerceIn(0, s.db.size - 1)
    if (b < a) return s.db[Math.round((lo + hi) / 2 / s.binHz).toInt().coerceIn(0, s.db.size - 1)]
    var p = 0.0
    for (k in k0..k1) p += 10.0.pow(s.db[k] / 10.0)
    return (10 * log10(maxOf(1e-20, p / (k1 - k0 + 1)))).toFloat()
}

/** 单个参照的频带范围：参照电平 ± [marginDb]。 */
fun bandRanges(ref: AvgSpectrum, maxHz: Double, marginDb: Float): List<BandRange> =
    compareBands(maxHz).map { (lo, hi) -> val v = bandLevel(ref, lo, hi); BandRange(lo, hi, v - marginDb, v + marginDb) }

/** NG 超出范围 ≥ [thresholdDb] 的频带；相邻同号的合并为一条（取绝对值最大的超出量）。 */
fun bandDiffs(ref: List<BandRange>, ng: AvgSpectrum, thresholdDb: Float): List<BandDiff> {
    val out = ArrayList<BandDiff>()
    var lastIdx = -2
    ref.forEachIndexed { i, b ->
        val v = bandLevel(ng, b.loHz, b.hiHz)
        val ex = when { v > b.hi -> v - b.hi; v < b.lo -> v - b.lo; else -> 0f }
        if (abs(ex) < thresholdDb) return@forEachIndexed
        val prev = out.lastOrNull()
        if (prev != null && lastIdx == i - 1 && (prev.deltaDb > 0) == (ex > 0)) {
            out[out.size - 1] = BandDiff(prev.loHz, b.hiHz, if (abs(ex) > abs(prev.deltaDb)) ex else prev.deltaDb)
        } else out += BandDiff(b.loHz, b.hiHz, ex)
        lastIdx = i
    }
    return out
}

/**
 * NG 里新出现的窄带峰：局部最大值高出其 ±20 个频点的中位数 [prominenceDb]，且比参照同频处高 [excessDb]。
 * 频率用抛物线插值修正。按 NG 电平降序，最多 10 个。
 */
fun newPeaks(ref: AvgSpectrum, ng: AvgSpectrum, maxHz: Double, prominenceDb: Float = 10f, excessDb: Float = 10f): List<NewPeak> {
    val d = ng.db
    val last = minOf(d.size - 2, (maxHz / ng.binHz).toInt())
    val out = ArrayList<NewPeak>()
    var k = 2
    while (k <= last) {
        if (d[k] >= d[k - 1] && d[k] > d[k + 1]) {
            val nb = ((k - 20)..(k + 20)).filter { it in d.indices && abs(it - k) > 2 }.map { d[it] }.sorted()
            val med = nb[nb.size / 2]
            if (d[k] - med >= prominenceDb) {
                val den = d[k - 1] - 2 * d[k] + d[k + 1]
                val off = if (den < 0) 0.5 * (d[k - 1] - d[k + 1]) / den else 0.0
                val hz = (k + off) * ng.binHz
                val r = interp(ref, hz)
                if (d[k] - r >= excessDb) { out += NewPeak(hz, d[k], r); k += 3; continue }
            }
        }
        k++
    }
    return out.sortedByDescending { it.ngDb }.take(10)
}
