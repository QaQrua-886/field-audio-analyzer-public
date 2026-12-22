package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/** 一段有效信号（参照时间轴）及其细调后的延时。 */
data class Piece(val refRange: TimeRange, val delaySec: Double)

/**
 * 对齐结果。约定：NG 时间 = 参照时间 + delay（NG 录得晚则 delay > 0）。
 * [reliable] = false 时不应做逐点比较。
 */
data class Alignment(val delaySec: Double, val confidence: Float, val reliable: Boolean, val pieces: List<Piece>)

/** 参照时间 → NG 时间：在哪段用哪段的延时，段外用最近一段，没有段用全局延时。 */
fun Alignment.toNg(refSec: Double): Double {
    if (pieces.isEmpty()) return refSec + delaySec
    val p = pieces.firstOrNull { refSec >= it.refRange.startSec && refSec <= it.refRange.endSec }
        ?: pieces.minBy { minOf(abs(refSec - it.refRange.startSec), abs(refSec - it.refRange.endSec)) }
    return refSec + p.delaySec
}

/** 最大可对齐的起始延时（秒）。 */
const val MAX_LAG_SEC = 10.0
private const val PIECE_SEC = 3.0
private const val CHUNK_HALF_SEC = 0.25
private const val GLOBAL_FINE_SEC = 0.010
private const val PIECE_FINE_SEC = 0.020
private const val MIN_PEAK = 0.5

/**
 * 求 NG 相对参照的延时：
 * 1. 双方 5 ms 包络的"起音"序列（高出中位数部分的正向差分）做归一化互相关，搜索 ±[maxLagSec]，得粗延时与置信度；
 * 2. 在参照能量最大的 0.5 s 有效片段上对原始样本互相关细调（先 4 倍抽取粗找，再全分辨率 + 抛物线插值）；
 * 3. 有效信号每 [PIECE_SEC] 一段，在全局延时 ±20 ms 内逐段细调（跟踪时钟漂移）。
 * 采样率不同时 NG 线性插值到参照采样率。
 */
fun align(
    ref: ChannelSource, refRate: Int, refFrames: Long, refActive: List<TimeRange>,
    ng: ChannelSource, ngRate: Int, ngFrames: Long,
    maxLagSec: Double = MAX_LAG_SEC, checkCancel: () -> Unit = {},
): Alignment {
    val envR = envelopeDb(ref, 0, refFrames, refRate, checkCancel = checkCancel)
    val envN = envelopeDb(ng, 0, ngFrames, ngRate, checkCancel = checkCancel)
    val (lagF, ratio, reliable) = coarseLag(envR, envN, maxLagSec, checkCancel)
    val coarse = Math.round(lagF) * ENV_HOP_SEC
    if (!reliable) return Alignment(coarse, ratio, false, emptyList())

    val center = strongestCenter(ref, refRate, refFrames, refActive)
    val fine = center?.let { fineDelay(ref, refRate, refFrames, ng, ngRate, ngFrames, it, CHUNK_HALF_SEC, coarse, GLOBAL_FINE_SEC, checkCancel) }
    val global = fine?.takeIf { it.second >= MIN_PEAK }?.first ?: coarse

    val pieces = ArrayList<Piece>()
    for (a in refActive) {
        var s = a.startSec
        while (s < a.endSec - 1e-9) {
            checkCancel()
            val e = minOf(a.endSec, s + PIECE_SEC)
            val half = minOf(CHUNK_HALF_SEC, (e - s) / 2)
            val d = if (half >= 0.02) fineDelay(ref, refRate, refFrames, ng, ngRate, ngFrames, (s + e) / 2, half, global, PIECE_FINE_SEC, checkCancel) else null
            pieces += Piece(TimeRange(s, e), d?.takeIf { it.second >= MIN_PEAK }?.first ?: global)
            s = e
        }
    }
    return Alignment(global, ratio, true, pieces)
}

/**
 * 第 1 步：起音序列互相关得粗延时（帧，峰值处抛物线插值，可带小数）、置信度、是否可靠。
 * NG 里的短促咔嗒有自己的强起音，会稀释互相关：不可靠时包络先做 55 ms 中值滤波去掉短咔嗒再试（阶跃边沿位置不变）。
 */
private fun coarseLag(envR: FloatArray, envN: FloatArray, maxLagSec: Double, checkCancel: () -> Unit): Triple<Double, Float, Boolean> {
    val maxLag = (maxLagSec / ENV_HOP_SEC).toInt()
    val first = envXcorr(onsets(envR), onsets(envN), maxLag, checkCancel)
    if (first.peak >= MIN_PEAK && first.ratio >= 1.5f) return Triple(first.lag, first.ratio, true)
    val second = envXcorr(onsets(medianFilter(envR, MEDIAN_FRAMES)), onsets(medianFilter(envN, MEDIAN_FRAMES)), maxLag, checkCancel)
    if (second.peak >= MIN_PEAK && second.ratio >= 1.5f) return Triple(second.lag, second.ratio, true)
    return Triple(first.lag, first.ratio, false)
}

/**
 * 只用包络对齐（存下来的参照没有音频时用）。两个包络都是 [ENV_HOP_SEC] 一帧，与采样率无关。
 * 1. 粗对齐同 [align] 第 1 步（含中值滤波回退），峰值处抛物线插值得亚帧延时；
 * 2. 在参照全部有效信号（两端各放宽 0.25 s，含起止边沿）上，对线性幅度包络在粗延时 ±1 帧内做分数延时相关细调；
 * 3. 有效信号每 [PIECE_SEC] 一段，段内包络在全局延时 ±20 ms 内细调，峰值 < [MIN_PEAK] 的段用全局延时。
 */
fun alignEnvelopes(
    refEnv: FloatArray, refActive: List<TimeRange>, ngEnv: FloatArray,
    maxLagSec: Double = MAX_LAG_SEC, checkCancel: () -> Unit = {},
): Alignment {
    val (lagF, ratio, reliable) = coarseLag(refEnv, ngEnv, maxLagSec, checkCancel)
    if (!reliable) return Alignment(lagF * ENV_HOP_SEC, ratio, false, emptyList())
    val a = FloatArray(refEnv.size) { Math.pow(10.0, refEnv[it] / 20.0).toFloat() }
    val b = FloatArray(ngEnv.size) { Math.pow(10.0, ngEnv[it] / 20.0).toFloat() }
    fun idx(r: TimeRange, pad: Double) =
        maxOf(0, ((r.startSec - pad) / ENV_HOP_SEC).toInt()) until minOf(a.size, ((r.endSec + pad) / ENV_HOP_SEC).toInt() + 1)
    val all = refActive.map { idx(it, CHUNK_HALF_SEC) }
    val g = fracLag(a, b, all, lagF, 1.0, checkCancel)
    val global = (g?.takeIf { it.second >= MIN_PEAK }?.first ?: lagF) * ENV_HOP_SEC
    val pieces = ArrayList<Piece>()
    for (r in refActive) {
        var s = r.startSec
        while (s < r.endSec - 1e-9) {
            checkCancel()
            val e = minOf(r.endSec, s + PIECE_SEC)
            val d = fracLag(a, b, listOf(idx(TimeRange(s, e), CHUNK_HALF_SEC)), global / ENV_HOP_SEC, PIECE_FINE_SEC / ENV_HOP_SEC, checkCancel)
            pieces += Piece(TimeRange(s, e), d?.takeIf { it.second >= MIN_PEAK }?.let { it.first * ENV_HOP_SEC } ?: global)
            s = e
        }
    }
    return Alignment(global, ratio, true, pieces)
}

/** 分数延时搜索步长（帧）。 */
private const val FRAC_STEP = 0.1

/**
 * 在 [guess] ± [search] 帧内以 [FRAC_STEP] 为步长找 a[i] 与 b[i + L]（线性插值）在 [ranges] 上皮尔逊相关最大的 L，
 * 峰值处抛物线插值。返回（L 帧，峰值相关）；没有可比的样本返回 null。
 */
private fun fracLag(a: FloatArray, b: FloatArray, ranges: List<IntRange>, guess: Double, search: Double, checkCancel: () -> Unit): Pair<Double, Float>? {
    val steps = Math.round(search / FRAC_STEP).toInt()
    val c = DoubleArray(2 * steps + 1) { Double.NaN }
    for (k in c.indices) {
        if (k and 15 == 0) checkCancel()
        val lag = guess + (k - steps) * FRAC_STEP
        var n = 0; var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
        for (rg in ranges) for (i in rg) {
            val x = i + lag
            val j = kotlin.math.floor(x).toInt()
            if (j < 0 || j + 1 >= b.size) continue
            val f = x - j
            val u = a[i].toDouble(); val v = b[j] + (b[j + 1] - b[j]) * f
            n++; sa += u; sb += v; saa += u * u; sbb += v * v; sab += u * v
        }
        if (n < 8) continue
        val va = saa - sa * sa / n; val vb = sbb - sb * sb / n
        if (va <= 1e-20 || vb <= 1e-20) continue
        c[k] = (sab - sa * sb / n) / sqrt(va * vb)
    }
    val best = c.indices.filter { !c[it].isNaN() }.maxByOrNull { c[it] } ?: return null
    var off = 0.0
    if (best > 0 && best < c.size - 1 && !c[best - 1].isNaN() && !c[best + 1].isNaN()) {
        val den = c[best - 1] - 2 * c[best] + c[best + 1]
        if (den < 0) off = 0.5 * (c[best - 1] - c[best + 1]) / den
    }
    return guess + (best - steps + off) * FRAC_STEP to c[best].toFloat()
}

/** 中值滤波窗（帧，奇数）：11 × 5 ms = 55 ms，比咔嗒长、比测试信号的段落短。 */
private const val MEDIAN_FRAMES = 11

private fun medianFilter(x: FloatArray, w: Int): FloatArray {
    val h = w / 2; val buf = FloatArray(w)
    return FloatArray(x.size) { i ->
        var k = 0
        for (j in i - h..i + h) buf[k++] = x[j.coerceIn(0, x.size - 1)]
        buf.sort(); buf[h]
    }
}

/** 包络高出中位数的部分，3 点平滑后取正向差分（起音）。 */
private fun onsets(env: FloatArray): FloatArray {
    if (env.size < 3) return FloatArray(env.size)
    val med = env.sorted()[env.size / 2]
    val x = FloatArray(env.size) { maxOf(0f, env[it] - med) }
    val sm = FloatArray(env.size) { i -> (x[maxOf(0, i - 1)] + x[i] + x[minOf(env.size - 1, i + 1)]) / 3 }
    return FloatArray(env.size) { i -> if (i == 0) 0f else maxOf(0f, sm[i] - sm[i - 1]) }
}

/**
 * 归一化互相关 c(L) = Σ a[i]·b[i+L] / √(Σa²·Σb²)，两个能量和都只算**重叠部分**（NG 比参照短很多时
 * 不会被参照其余部分的能量压低）；重叠不足较短一方的一半的延时不考虑。
 * 返回最佳 L（峰值处抛物线插值，可带小数）、峰值、峰值 / ±20 帧外次高峰。
 */
private class Xcorr(val lag: Double, val peak: Float, val ratio: Float)

private fun envXcorr(a: FloatArray, b: FloatArray, maxLag: Int, checkCancel: () -> Unit): Xcorr {
    val pa = DoubleArray(a.size + 1); for (i in a.indices) pa[i + 1] = pa[i] + a[i].toDouble() * a[i]
    val pb = DoubleArray(b.size + 1); for (i in b.indices) pb[i + 1] = pb[i] + b[i].toDouble() * b[i]
    if (pa.last() <= 1e-12 || pb.last() <= 1e-12) return Xcorr(0.0, 0f, 0f)
    val minOverlap = minOf(a.size, b.size) / 2
    val c = DoubleArray(2 * maxLag + 1)
    for (k in c.indices) {
        if (k and 255 == 0) checkCancel()
        val lag = k - maxLag
        val i0 = maxOf(0, -lag); val i1 = minOf(a.size, b.size - lag)
        if (i1 - i0 < maxOf(1, minOverlap)) continue
        val ea = pa[i1] - pa[i0]; val eb = pb[i1 + lag] - pb[i0 + lag]
        if (ea <= 1e-12 || eb <= 1e-12) continue
        var s = 0.0
        for (i in i0 until i1) s += a[i] * b[i + lag]
        c[k] = s / sqrt(ea * eb)
    }
    val best = c.indices.maxBy { c[it] }
    val second = c.indices.filter { abs(it - best) > 20 }.maxOfOrNull { c[it] } ?: 0.0
    val ratio = if (second <= 1e-9) 100f else (c[best] / second).toFloat()
    var off = 0.0
    if (best > 0 && best < c.size - 1) {
        val den = c[best - 1] - 2 * c[best] + c[best + 1]
        if (den < 0) off = (0.5 * (c[best - 1] - c[best + 1]) / den).coerceIn(-0.5, 0.5)
    }
    return Xcorr(best - maxLag + off, c[best].toFloat(), ratio)
}

/** 参照有效信号中能量最大的 0.5 s 片段的中心时间；没有有效信号返回 null。 */
private fun strongestCenter(ref: ChannelSource, rate: Int, frames: Long, active: List<TimeRange>): Double? {
    if (active.isEmpty()) return null
    val env = envelopeDb(ref, 0, frames, rate)
    val w = (2 * CHUNK_HALF_SEC / ENV_HOP_SEC).toInt()
    var best: Double? = null; var bestE = -1.0
    for (a in active) {
        val i0 = (a.startSec / ENV_HOP_SEC).toInt(); val i1 = minOf(env.size, (a.endSec / ENV_HOP_SEC).toInt())
        if (i1 - i0 < 2) continue
        val win = minOf(w, i1 - i0)
        var s = 0.0
        for (i in i0 until i0 + win) s += Math.pow(10.0, env[i] / 10.0)
        var i = i0
        while (true) {
            if (s > bestE) { bestE = s; best = (i + win / 2.0) * ENV_HOP_SEC }
            if (i + win >= i1) break
            s += Math.pow(10.0, env[i + win] / 10.0) - Math.pow(10.0, env[i] / 10.0)
            i++
        }
    }
    return best
}

/** 读 NG 在参照采样率网格上的样本：时间从 [t0] 开始，共 [n] 个（线性插值）。 */
private fun readResampled(ng: ChannelSource, ngRate: Int, ngFrames: Long, refRate: Int, t0: Double, n: Int): FloatArray {
    val out = FloatArray(n)
    val p0 = floor(t0 * ngRate).toLong() - 1
    val p1 = floor((t0 + n.toDouble() / refRate) * ngRate).toLong() + 2
    val s = maxOf(0L, p0); val e = minOf(ngFrames, p1)
    if (e <= s) return out
    val buf = FloatArray((e - s).toInt())
    val got = ng.read(s, buf.size, buf)
    for (i in 0 until n) {
        val x = (t0 + i.toDouble() / refRate) * ngRate - s
        val k = floor(x).toInt()
        if (k < 0 || k + 1 >= got) continue
        val f = (x - k).toFloat()
        out[i] = buf[k] + (buf[k + 1] - buf[k]) * f
    }
    return out
}

/**
 * 在 [center] ± [half] 的参照片段上，于 [guess] ± [search] 内找延时（秒）。返回（延时，归一化峰值）。
 */
private fun fineDelay(
    ref: ChannelSource, refRate: Int, refFrames: Long, ng: ChannelSource, ngRate: Int, ngFrames: Long,
    center: Double, half: Double, guess: Double, search: Double, checkCancel: () -> Unit,
): Pair<Double, Float>? {
    val start = ((center - half) * refRate).toLong().coerceIn(0L, refFrames)
    val len = minOf((2 * half * refRate).toInt(), (refFrames - start).toInt())
    if (len < 64) return null
    val r = FloatArray(len); val got = ref.read(start, len, r); if (got < len) r.fill(0f, maxOf(0, got), len)
    val s = (search * refRate).toInt()
    val t0 = start.toDouble() / refRate + guess - search
    val g = readResampled(ng, ngRate, ngFrames, refRate, t0, len + 2 * s)
    checkCancel()
    // 4 倍抽取（4 点平均）粗找
    val d = 4
    val rd = FloatArray(len / d) { i -> (r[i * d] + r[i * d + 1] + r[i * d + 2] + r[i * d + 3]) / 4 }
    val gd = FloatArray(g.size / d) { i -> (g[i * d] + g[i * d + 1] + g[i * d + 2] + g[i * d + 3]) / 4 }
    val kd = bestLag(rd, gd, 0, (2 * s) / d)?.first?.toInt() ?: return null
    checkCancel()
    val (k, peak) = bestLag(r, g, maxOf(0, kd * d - 2 * d), minOf(2 * s, kd * d + 2 * d), parabolic = true) ?: return null
    return (t0 + k / refRate) - start.toDouble() / refRate to peak
}

/** 在 k ∈ [k0, k1] 内找 Σ r[i]·g[i+k] / √(Σr²Σg²) 最大的 k（可抛物线插值）。 */
private fun bestLag(r: FloatArray, g: FloatArray, k0: Int, k1: Int, parabolic: Boolean = false): Pair<Double, Float>? {
    val er = r.sumOf { it.toDouble() * it }
    if (er <= 1e-12) return null
    val n = r.size
    val hi = minOf(k1, g.size - n)
    if (hi < k0) return null
    val c = DoubleArray(hi - k0 + 1)
    for (k in k0..hi) {
        var s = 0.0; var eg = 0.0
        for (i in 0 until n) { val v = g[i + k]; s += r[i] * v; eg += v.toDouble() * v }
        c[k - k0] = if (eg <= 1e-12) 0.0 else s / sqrt(er * eg)
    }
    val b = c.indices.maxBy { c[it] }
    var off = 0.0
    if (parabolic && b > 0 && b < c.size - 1) {
        val den = c[b - 1] - 2 * c[b] + c[b + 1]
        if (den < 0) off = 0.5 * (c[b - 1] - c[b + 1]) / den
    }
    return (k0 + b + off) to c[b].toFloat()
}
