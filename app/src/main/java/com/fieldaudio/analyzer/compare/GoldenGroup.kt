package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import kotlin.math.abs

/** MAD → 标准差的换算系数（正态分布）。 */
private const val MAD_K = 1.4826f
/** 金样 ≥ 3 个时范围半宽 = 3 × 离散度。 */
private const val SPREAD_K = 3f

private fun median(v: FloatArray, n: Int): Float {
    val s = v.copyOf(n); s.sort()
    return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
}

private fun medianD(v: DoubleArray, n: Int): Double {
    val s = v.copyOf(n); s.sort()
    return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
}

/** 3 × 1.4826 × MAD（dB）。 */
private fun spread(v: FloatArray, n: Int, med: Float): Float {
    val d = FloatArray(n) { abs(v[it] - med) }
    return SPREAD_K * MAD_K * median(d, n)
}

/**
 * 本金样的包络换到锚点时间轴：锚点时间 t 处取本金样 t + [Golden.delayToAnchorSec] 处的值（线性插值）。
 * 第一个金样被删掉后，剩下最早的那个充当锚点，但它的包络在自己的时间轴上，而所有指纹都在原锚点时间轴上。
 * 超出本金样范围处取端点值（填底噪下限会在边界造出假起音）。
 */
fun Golden.anchorEnvelope(): FloatArray {
    if (delayToAnchorSec == 0.0 || env.isEmpty()) return env
    val n = maxOf(1, (fp.endSec / ENV_HOP_SEC).toInt())
    val d = delayToAnchorSec / ENV_HOP_SEC
    return FloatArray(n) { i ->
        val x = (i + d).coerceIn(0.0, (env.size - 1).toDouble())
        val j = minOf(kotlin.math.floor(x).toInt(), env.size - 1)
        if (j + 1 >= env.size) env[j] else env[j] + (env[j + 1] - env[j]) * (x - j).toFloat()
    }
}

/**
 * 一组值（前 [n] 个有效）的正常范围：n = 0 → (NaN, NaN)；n ≤ 2 → [min − margin, max + margin]；
 * n ≥ 3 → median ± max(margin, 3 × 1.4826 × MAD)。
 */
internal fun groupRange(v: FloatArray, n: Int, margin: Float): Pair<Float, Float> = when {
    n == 0 -> Float.NaN to Float.NaN
    n <= 2 -> { var lo = v[0]; var hi = v[0]; for (i in 1 until n) { lo = minOf(lo, v[i]); hi = maxOf(hi, v[i]) }; lo - margin to hi + margin }
    else -> { val m = median(v, n); val h = maxOf(margin, spread(v, n, m)); m - h to m + h }
}

/** 每个频点的功率中位数；没有金样有这条谱返回 null。 */
private fun medianSpectrum(specs: List<AvgSpectrum>): AvgSpectrum? {
    if (specs.isEmpty()) return null
    val a = specs[0]
    val use = specs.filter { it.db.size == a.db.size && it.binHz == a.binHz }
    val buf = DoubleArray(use.size)
    val db = FloatArray(a.db.size) { k ->
        for (i in use.indices) buf[i] = dbToPow(use[i].db[k])
        powToDb(medianD(buf, use.size))
    }
    return AvgSpectrum(db, a.binHz, use.sumOf { it.frames }, a.n, a.window)
}

/** 波形指标合并：削波点数取最大、RMS 取中位数、峰值取最大、断续与脉冲取并集（都已在锚点时间轴上）。 */
private fun mergeWave(ws: List<WaveStats>): WaveStats {
    val rms = median(FloatArray(ws.size) { ws[it].rmsDb }, ws.size)
    val drops = ws.flatMap { it.dropouts }.sortedBy { it.startSec }
    val merged = ArrayList<TimeRange>()
    for (d in drops) {
        val last = merged.lastOrNull()
        if (last != null && d.startSec <= last.endSec) merged[merged.size - 1] = TimeRange(last.startSec, maxOf(last.endSec, d.endSec))
        else merged += d
    }
    val imps = ArrayList<Double>()
    for (t in ws.flatMap { it.impulses }.sorted()) if (imps.isEmpty() || t - imps.last() >= 0.05) imps += t
    return WaveStats(rms, ws.maxOf { it.peakDb }, ws.maxOf { it.clipCount }, merged, imps)
}

/**
 * 金样组参照：[goldens] 第一个为锚点（决定分区与时间轴），至少 1 个。所有金样的指纹已在锚点时间轴上。
 * 每格 / 每频带只用覆盖到它的金样算范围（见 [groupRange]），一个都没覆盖的格子为 NaN、不参与比较。
 */
fun goldenReference(goldens: List<Golden>): Reference {
    require(goldens.isNotEmpty()) { "至少需要一个金样" }
    val anchor = goldens[0]
    val fps = goldens.map { it.fp }
    val g0 = anchor.fp.grid
    val m = goldens.size
    // 每格的覆盖值直接从各金样的网格里取（不另存一份：10 分钟的网格有约 300 万格）
    val grids = fps.map { it.grid }.filter { it.rows == g0.rows }
    val scratch = FloatArray(m)
    /** 第 [i] 格各金样的非 NaN 值写入 [out]，返回个数。 */
    fun gather(i: Int, out: FloatArray): Int {
        val c = i / g0.rows
        var n = 0
        for (g in grids) { if (c >= g.cols) continue; val v = g.db[i]; if (!v.isNaN()) out[n++] = v }
        return n
    }
    val pw = DoubleArray(m)
    val medDb = FloatArray(g0.db.size) { i ->
        val n = gather(i, scratch)
        if (n == 0) Float.NaN else { for (k in 0 until n) pw[k] = dbToPow(scratch[k]); powToDb(medianD(pw, n)) }
    }
    val grid = TfGrid(g0.rows, g0.cols, g0.bandEdgesHz, g0.colTimesSec, medDb)
    val act = medianSpectrum(fps.mapNotNull { it.activeSpec })
    val noi = medianSpectrum(fps.mapNotNull { it.noiseSpec })
    val wave = mergeWave(fps.map { it.wave })
    val rmsV = FloatArray(m) { fps[it].wave.rmsDb }
    val tol = if (m >= 3) spread(rmsV, m, median(rmsV, m)) else rmsV.max() - rmsV.min()
    val fp = Fingerprint(anchor.fp.rate, anchor.fp.startSec, anchor.fp.endSec, anchor.fp.partition, grid, act, noi, wave)
    return object : Reference {
        override val fp = fp
        override val activeSpec = act
        override val noiseSpec = noi
        override val envelope: FloatArray? = anchor.anchorEnvelope()
        override val members = m
        override val wave = wave
        override val levelTolDb = tol

        override fun grid(margin: Float): RangeGrid {
            val lo = FloatArray(medDb.size); val hi = FloatArray(medDb.size); val buf = FloatArray(m)
            for (i in medDb.indices) { val (a, b) = groupRange(buf, gather(i, buf), margin); lo[i] = a; hi[i] = b }
            return RangeGrid(g0.rows, g0.cols, lo, hi)
        }

        override fun bands(region: Region, margin: Float, maxHz: Double): List<BandRange> {
            val v = FloatArray(m)
            return compareBands(maxHz).mapNotNull { (lo, hi) ->
                var n = 0
                for (f in fps) {
                    val level: Float? = when (region) {
                        Region.NOISE -> f.noiseSpec?.let { bandLevel(it, lo, hi) }
                        Region.ALL -> (f.activeSpec ?: f.noiseSpec)?.let { bandLevel(it, lo, hi) }
                        Region.ACTIVE -> f.activeSpec?.let { a ->
                            // 任一金样信噪比不足的频带不给（那里的差异由底噪段比较负责）
                            signalLevel(bandLevel(a, lo, hi), f.noiseSpec?.let { bandLevel(it, lo, hi) }) ?: return@mapNotNull null
                        }
                    }
                    if (level != null) v[n++] = level
                }
                if (n == 0) null else groupRange(v, n, margin).let { (a, b) -> BandRange(lo, hi, a, b) }
            }
        }
    }
}
