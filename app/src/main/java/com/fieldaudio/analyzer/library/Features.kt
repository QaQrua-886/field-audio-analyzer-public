package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.compare.SpecPair
import com.fieldaudio.analyzer.compare.bandLevel
import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.interp
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max

/** 缺陷特征版本：特征算法改动后加 1，旧样本标"需要重算"、不参与匹配。 */
const val LIB_FEATURE_VERSION = 1

/** 固定频段（与采样率、灵敏度无关）。 */
val LIB_BANDS: List<Pair<Double, Double>> =
    doubleArrayOf(20.0, 45.0, 90.0, 180.0, 355.0, 710.0, 1400.0, 2800.0, 5600.0, 11200.0, 20000.0).toList().zipWithNext()

private fun bandLabel(b: Pair<Double, Double>): String {
    fun f(x: Double) = if (x >= 1000) "%.1fk".format(x / 1000).replace(".0k", "k") else "%.0f".format(x)
    return "${f(b.first)}–${f(b.second)} Hz"
}

// 维的下标
const val ACTIVE_BANDS_START = 0
const val NOISE_BANDS_START = 10
const val PEAK_DB = 20
const val PEAK_LOG2HZ = 21
const val MAP_POS_START = 22
const val MAP_NEG = 32
const val MAP_IMPULSIVE = 33
const val WAVE_RMS = 34
const val WAVE_CLIP = 35
const val WAVE_DROP = 36
const val WAVE_IMP = 37
const val DISSIMILARITY = 38

/** 每维的中文名（界面"最接近的特征差异"用）。 */
val FEATURE_NAMES: List<String> = buildList {
    LIB_BANDS.forEach { add("有效段 ${bandLabel(it)} 电平差") }
    LIB_BANDS.forEach { add("底噪段 ${bandLabel(it)} 电平差") }
    add("窄带峰强度"); add("窄带峰频率")
    LIB_BANDS.forEach { add("时频图 ${bandLabel(it)} NG 高") }
    add("时频图 NG 低（缺失）"); add("差异集中程度（脉冲性）")
    add("整体电平差"); add("削波"); add("中断"); add("脉冲"); add("整体不相似度")
}

/** 每维标准差下限：dB 维 1.0，频率（log2）0.3，比例 0.05，计数（log1p）0.3。 */
val FEATURE_FLOOR: FloatArray = FloatArray(FEATURE_NAMES.size) { i ->
    when (i) {
        PEAK_LOG2HZ, WAVE_CLIP, WAVE_DROP, WAVE_IMP -> 0.3f
        MAP_IMPULSIVE, DISSIMILARITY -> 0.05f
        else -> 1.0f
    }
}

private const val BAND_CLAMP_DB = 40f
private const val PEAK_MIN_DB = 6f

/** 平均谱对应的采样率（binHz × n）。 */
private fun AvgSpectrum.rate() = binHz * n

/** 两谱可比的最高频率：较低的奈奎斯特，采样率不同时再取 90%（与对比引擎一致）。 */
private fun commonMaxHz(p: SpecPair): Double {
    val a = p.ref.rate(); val b = p.ng.rate()
    return minOf(a, b) / 2 * (if (abs(a - b) > 1) 0.9 else 1.0)
}

private fun bandDiffs(p: SpecPair?, out: FloatArray, start: Int) {
    if (p == null) return
    val maxHz = commonMaxHz(p)
    LIB_BANDS.forEachIndexed { i, (lo, hi) ->
        if (hi <= maxHz + 1e-6) out[start + i] = (bandLevel(p.ng, lo, hi) - bandLevel(p.ref, lo, hi)).coerceIn(-BAND_CLAMP_DB, BAND_CLAMP_DB)
    }
}

/** 窄带峰：逐频点 NG − 参照，减去 ±20 点内的中位数，取最大值及其频率。 */
private fun peak(p: SpecPair?, out: FloatArray) {
    if (p == null) return
    val ng = p.ng; val maxHz = commonMaxHz(p)
    val last = minOf(ng.db.size - 1, (maxHz / ng.binHz).toInt())
    val first = maxOf(1, (LIB_BANDS.first().first / ng.binHz).toInt())
    if (last - first < 10) return
    val d = FloatArray(last + 1) { k -> if (k < first) 0f else ng.db[k] - interp(p.ref, k * ng.binHz) }
    var best = Float.NEGATIVE_INFINITY; var bestK = -1
    val buf = FloatArray(41)
    for (k in first..last) {
        var n = 0
        for (j in maxOf(first, k - 20)..minOf(last, k + 20)) buf[n++] = d[j]
        val s = buf.copyOf(n); s.sort()
        val ex = d[k] - s[n / 2]
        if (ex > best) { best = ex; bestK = k }
    }
    out[PEAK_DB] = best
    if (best >= PEAK_MIN_DB) out[PEAK_LOG2HZ] = (ln(bestK * ng.binHz) / ln(2.0)).toFloat()
}

/** 差异图：各频段正差值均值、负差值均值、能量最大的 5% 列所占能量比例。 */
private fun mapFeatures(r: CompareReport, out: FloatArray) {
    val img = r.diffImage ?: return
    val lnLo = ln(img.loHz); val lnHi = ln(img.hiHz)
    val rowHz = DoubleArray(img.rows) { kotlin.math.exp(lnLo + (it + 0.5) / img.rows * (lnHi - lnLo)) }
    val pos = DoubleArray(LIB_BANDS.size); val cnt = IntArray(LIB_BANDS.size)
    var neg = 0.0; var negN = 0
    val colE = DoubleArray(img.cols)
    for (c in 0 until img.cols) for (row in 0 until img.rows) {
        val v = img.db[c * img.rows + row]; if (v.isNaN()) continue
        val b = LIB_BANDS.indexOfFirst { rowHz[row] >= it.first && rowHz[row] < it.second }
        if (b >= 0) { pos[b] += max(0f, v).toDouble(); cnt[b]++ }
        neg += max(0f, -v).toDouble(); negN++
        colE[c] += v.toDouble() * v
    }
    for (b in LIB_BANDS.indices) if (cnt[b] > 0) out[MAP_POS_START + b] = (pos[b] / cnt[b]).toFloat()
    if (negN > 0) out[MAP_NEG] = (neg / negN).toFloat()
    val total = colE.sum()
    if (total > 1e-9) {
        val top = maxOf(1, Math.ceil(img.cols * 0.05).toInt())
        out[MAP_IMPULSIVE] = (colE.sortedDescending().take(top).sum() / total).toFloat()
    }
}

/**
 * 一次对比的缺陷特征向量（长度 [FEATURE_NAMES].size，缺失维为 NaN）。
 * 全部用与灵敏度阈值无关的量：固定频段的电平差、差异图能量分布、波形计数。
 */
fun defectFeatures(rep: CompareReport): FloatArray {
    val out = FloatArray(FEATURE_NAMES.size) { Float.NaN }
    val active = rep.spectra.firstOrNull { it.label == "有效信号段" }
    val noise = rep.spectra.firstOrNull { it.label == "底噪段" }
    bandDiffs(active, out, ACTIVE_BANDS_START)
    bandDiffs(noise, out, NOISE_BANDS_START)
    peak(noise ?: active, out)
    mapFeatures(rep, out)
    rep.wave?.let { w ->
        out[WAVE_RMS] = w.rmsDb
        out[WAVE_CLIP] = ln1p(max(0L, w.clipDelta).toDouble()).toFloat()
        out[WAVE_DROP] = ln1p(w.newDropouts.toDouble()).toFloat()
        out[WAVE_IMP] = ln1p(w.newImpulses.toDouble()).toFloat()
    }
    rep.similarity?.let { out[DISSIMILARITY] = 1 - it }
    return out
}
