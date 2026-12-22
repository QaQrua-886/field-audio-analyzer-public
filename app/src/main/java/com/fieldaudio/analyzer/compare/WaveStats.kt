package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlin.math.abs
import kotlin.math.log10

/** 波形指标。时间相对 startFrame（秒）。 */
data class WaveStats(val rmsDb: Float, val peakDb: Float, val clipCount: Long, val dropouts: List<TimeRange>, val impulses: List<Double>)

private const val CLIP = 0.999f
private const val DROP_WIN_SEC = 0.01
private const val DROP_MIN_SEC = 0.02
private const val IMP_WIN_SEC = 0.001
private const val IMP_CTX = 50 // 前后各 50 个 1 ms 窗
private const val IMP_DB = 20.0

private fun toDb(p: Double) = if (p <= 1e-16) ENV_FLOOR_DB else maxOf(ENV_FLOOR_DB, (10 * log10(p)).toFloat())

/**
 * - 削波：|x| ≥ 0.999 的点数
 * - 断续：[active] 段内 10 ms RMS 低于 [floorDb] + 6 dB 且持续 ≥ 20 ms
 * - 脉冲：1 ms 窗峰值比前、后各 50 ms 的 RMS 中较大者高 ≥ 20 dB（只比一侧会把扫频起音误报成脉冲）；间隔 < 50 ms 的合并
 */
fun waveStats(
    src: ChannelSource, rate: Int, startFrame: Long, endFrame: Long,
    active: List<TimeRange>, floorDb: Float, checkCancel: () -> Unit = {},
): WaveStats {
    val w = maxOf(1, (IMP_WIN_SEC * rate).toInt())
    val nWin = ((endFrame - startFrame) / w).toInt()
    val winPow = DoubleArray(nWin); val winPeak = FloatArray(nWin)
    var sum = 0.0; var peak = 0f; var clips = 0L; var count = 0L
    val buf = FloatArray(w * 1024)
    var i = 0
    while (i < nWin) {
        checkCancel()
        val m = minOf(1024, nWin - i)
        val got = src.read(startFrame + i.toLong() * w, m * w, buf)
        for (k in 0 until m) {
            var s = 0.0; var pk = 0f
            for (j in k * w until (k + 1) * w) {
                val v = if (j < got) buf[j] else 0f
                val a = abs(v)
                s += v.toDouble() * v; if (a > pk) pk = a; if (a >= CLIP) clips++
            }
            winPow[i + k] = s / w; winPeak[i + k] = pk
            sum += s; count += w; if (pk > peak) peak = pk
        }
        i += m
    }
    // 断续：10 ms 窗 = 10 个 1 ms 窗的平均
    val per = maxOf(1, (DROP_WIN_SEC / IMP_WIN_SEC).toInt())
    val wSec = w.toDouble() / rate
    val dropouts = ArrayList<TimeRange>()
    for (a in active) {
        val d0 = (a.startSec / (wSec * per)).toInt(); val d1 = minOf(nWin / per, (a.endSec / (wSec * per)).toInt())
        var run = -1
        for (d in d0..d1) {
            val low = d < d1 && toDb((0 until per).sumOf { winPow[d * per + it] } / per) < floorDb + 6
            if (low && run < 0) run = d
            if (!low && run >= 0) {
                if ((d - run) * per * wSec >= DROP_MIN_SEC - 1e-9) dropouts += TimeRange(run * per * wSec, d * per * wSec)
                run = -1
            }
        }
    }
    // 脉冲
    val pre = DoubleArray(nWin + 1)
    for (k in 0 until nWin) pre[k + 1] = pre[k] + winPow[k]
    val impulses = ArrayList<Double>()
    for (k in IMP_CTX until nWin - IMP_CTX) {
        val before = (pre[k] - pre[k - IMP_CTX]) / IMP_CTX
        val after = (pre[k + 1 + IMP_CTX] - pre[k + 1]) / IMP_CTX
        val ctx = toDb(maxOf(before, after))
        val pk = winPeak[k]
        if (pk <= 0f || 20 * log10(pk.toDouble()) - ctx < IMP_DB) continue
        val t = k * wSec
        if (impulses.isNotEmpty() && t - impulses.last() < IMP_CTX * IMP_WIN_SEC) continue
        impulses += t
    }
    val rms = if (count > 0) toDb(sum / count) else ENV_FLOOR_DB
    val peakDb = if (peak > 0f) maxOf(ENV_FLOOR_DB, (20 * log10(peak.toDouble())).toFloat()) else ENV_FLOOR_DB
    return WaveStats(rms, peakDb, clips, dropouts, impulses)
}
