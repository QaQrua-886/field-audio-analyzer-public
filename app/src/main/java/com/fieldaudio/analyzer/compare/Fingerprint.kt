package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.ChannelSource
import com.fieldaudio.analyzer.dsp.WindowType
import com.fieldaudio.analyzer.dsp.averagedSpectrum
import kotlin.math.log10
import kotlin.math.pow

/** 平均谱 FFT 长度、时频网格 FFT 长度。 */
const val FP_SPEC_N = 8192
const val FP_GRID_N = 2048
/** 底噪段两端各去掉的保护时间（避免有效信号边缘漏进底噪谱）。 */
private const val NOISE_GUARD_SEC = 0.05

/**
 * 参照文件一段范围的分析结果。时间一律是参照文件内的绝对时间（秒）。
 * partition 的有效 / 底噪段已裁到 [startSec, endSec]。
 */
class Fingerprint(
    val rate: Int, val startSec: Double, val endSec: Double, val partition: Partition,
    val grid: TfGrid, val activeSpec: AvgSpectrum?, val noiseSpec: AvgSpectrum?, val wave: WaveStats,
)

fun List<TimeRange>.clipTo(s: Double, e: Double): List<TimeRange> =
    mapNotNull { r -> val a = maxOf(r.startSec, s); val b = minOf(r.endSec, e); if (b > a) TimeRange(a, b) else null }

/** 底噪段两端各收缩 [NOISE_GUARD_SEC]，太短的丢掉。 */
fun guardNoise(list: List<TimeRange>): List<TimeRange> =
    list.map { TimeRange(it.startSec + NOISE_GUARD_SEC, it.endSec - NOISE_GUARD_SEC) }.filter { it.length >= 0.1 }

internal fun dbToPow(db: Float) = 10.0.pow(db / 10.0)
internal fun powToDb(p: Double): Float = if (p <= 1e-20) -200f else (10 * log10(p)).toFloat()

/**
 * 多个时间段合起来的 Welch 平均谱（按帧数加权）。段长不足 [n] 的只在没有更长段时使用（补零会让电平偏低）。
 * 没有可用的段返回 null。
 */
fun regionSpectrum(
    src: ChannelSource, rate: Int, frames: Long, ranges: List<TimeRange>,
    n: Int = FP_SPEC_N, checkCancel: () -> Unit = {},
): AvgSpectrum? {
    val rs = ranges.map { (it.startSec * rate).toLong().coerceIn(0L, frames) to (it.endSec * rate).toLong().coerceIn(0L, frames) }
        .filter { it.second - it.first >= 256 }
    if (rs.isEmpty()) return null
    val use = rs.filter { it.second - it.first >= n }.ifEmpty { rs }
    val acc = DoubleArray(n / 2 + 1)
    var total = 0
    for ((s, e) in use) {
        val sp = averagedSpectrum(src, s, e, rate, n, WindowType.BLACKMAN_HARRIS, checkCancel = checkCancel)
        for (k in acc.indices) acc[k] += dbToPow(sp.db[k]) * sp.frames
        total += sp.frames
    }
    return AvgSpectrum(FloatArray(acc.size) { powToDb(acc[it] / total) }, rate.toDouble() / n, total, n, WindowType.BLACKMAN_HARRIS)
}

/**
 * 参照文件 [startFrame, endFrame) 的指纹。分区在 [0, totalFrames) 整个文件上估计再裁到范围内
 * （只选了有效信号的一段时，单看选区估不出底噪）。
 */
fun fingerprint(
    src: ChannelSource, rate: Int, startFrame: Long, endFrame: Long,
    maxHz: Double = rate / 2.0, totalFrames: Long = endFrame, checkCancel: () -> Unit = {},
): Fingerprint {
    val tf = maxOf(totalFrames, endFrame)
    val p = partition(envelopeDb(src, 0, tf, rate, checkCancel = checkCancel))
    val s = startFrame.toDouble() / rate; val e = endFrame.toDouble() / rate
    val act = p.active.clipTo(s, e); val noi = p.noise.clipTo(s, e)
    val cols = maxOf(0, ((e - s) / GRID_HOP_SEC).toInt())
    val times = DoubleArray(cols) { s + GRID_HOP_SEC / 2 + it * GRID_HOP_SEC }
    val grid = tfGrid(src, rate, tf, times, bandEdges(maxHz, rate.toDouble() / FP_GRID_N), FP_GRID_N, checkCancel = checkCancel)
    val activeSpec = regionSpectrum(src, rate, tf, act, checkCancel = checkCancel)
    val noiseSpec = regionSpectrum(src, rate, tf, guardNoise(noi), checkCancel = checkCancel)
    val wave = waveStats(src, rate, startFrame, endFrame, act.map { TimeRange(it.startSec - s, it.endSec - s) }, p.floorDb, checkCancel)
    return Fingerprint(rate, s, e, Partition(p.floorDb, act, noi), grid, activeSpec, noiseSpec, wave)
}

enum class Region { ACTIVE, NOISE, ALL }

/**
 * 对比的参照：给出每个格子 / 频带的正常范围。单基准 = 基准值 ± 余量；第 3 份计划的金样组提供多样本范围。
 * ACTIVE 频带是减去底噪后的信号电平，信噪比不足 10 dB 的频带不给（那里的差异由底噪段比较负责）。
 */
interface Reference {
    val fp: Fingerprint
    val activeSpec: AvgSpectrum?
    val noiseSpec: AvgSpectrum?
    fun grid(margin: Float): RangeGrid
    fun bands(region: Region, margin: Float, maxHz: Double): List<BandRange>
    /** 对齐用包络：单基准为 null（有音频可用）；金样组为锚点包络。 */
    val envelope: FloatArray?
    /** 参照里的样本数：单基准 1。 */
    val members: Int
    /** 波形指标（时间相对 fp.startSec）。 */
    val wave: WaveStats
    /** 整体电平的正常波动（dB）：单基准 0。 */
    val levelTolDb: Float
}

/** 有效信号减去底噪后的电平；信号不比底噪高 [minSnrDb] 时返回 null。 */
fun signalLevel(active: Float, noise: Float?, minSnrDb: Float = 10f): Float? {
    if (noise == null) return active
    if (active - noise < minSnrDb) return null
    return powToDb(dbToPow(active) - dbToPow(noise))
}

fun singleReference(fp: Fingerprint): Reference = object : Reference {
    override val fp = fp
    override val activeSpec = fp.activeSpec
    override val noiseSpec = fp.noiseSpec
    override fun grid(margin: Float) = rangeOf(fp.grid, margin)
    override fun bands(region: Region, margin: Float, maxHz: Double) = specBandRanges(activeSpec, noiseSpec, region, margin, maxHz)
    override val envelope: FloatArray? = null
    override val members = 1
    override val wave = fp.wave
    override val levelTolDb = 0f
}

/** 单个参照平均谱的频带范围（ACTIVE 为减去底噪后的信号电平，见 [Reference]）。 */
fun specBandRanges(activeSpec: AvgSpectrum?, noiseSpec: AvgSpectrum?, region: Region, margin: Float, maxHz: Double): List<BandRange> = when (region) {
    Region.NOISE -> noiseSpec?.let { bandRanges(it, maxHz, margin) } ?: emptyList()
    Region.ALL -> (activeSpec ?: noiseSpec)?.let { bandRanges(it, maxHz, margin) } ?: emptyList()
    Region.ACTIVE -> {
        val a = activeSpec
        if (a == null) emptyList() else compareBands(maxHz).mapNotNull { (lo, hi) ->
            signalLevel(bandLevel(a, lo, hi), noiseSpec?.let { bandLevel(it, lo, hi) })?.let { BandRange(lo, hi, it - margin, it + margin) }
        }
    }
}
