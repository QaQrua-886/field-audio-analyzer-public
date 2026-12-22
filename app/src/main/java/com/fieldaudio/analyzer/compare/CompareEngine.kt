package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.ChannelSource
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

/** 灵敏度：时频格阈值、频带阈值、单基准余量（dB）。 */
enum class Sensitivity(val label: String, val tfDb: Float, val bandDb: Float, val marginDb: Float) {
    LOW("低", 15f, 6f, 4f), MID("中", 10f, 4f, 3f), HIGH("高", 6f, 2f, 2f)
}

enum class Source { FFT, TF, WAVE, ALIGN }

/** 发现的具体种类（决定结论里的问题类别）。 */
enum class Kind { TF, BAND, NEW_PEAK, CLIP, DROPOUT, IMPULSE, LEVEL, NOISE_RISE }

/**
 * 一条差异。[refTime] 为参照文件内的时间（跳转时再按延时换算到 NG）；[deltaDb] 为 NG 相对参照的差（正 = NG 高）。
 * 削波 / 脉冲 / 中断的 deltaDb 是名义值（检测阈值），只用于排序和判定。
 */
data class Finding(
    val source: Source, val region: Region, val kind: Kind, val refTime: TimeRange?, val freq: Pair<Double, Double>?,
    val deltaDb: Float, val shape: Shape?, val score: Float, val text: String,
)

enum class Verdict(val label: String) { SAME("未发现明显差异"), MINOR("有轻微差异"), DIFFERENT("有明显差异"), NONE("未做比较") }

/** 结论表格的一行：一个问题类别及其代表性发现。 */
data class ConclusionRow(val category: String, val where: String, val diff: String, val source: Source, val count: Int)

data class Conclusion(val verdict: Verdict, val text: String, val rows: List<ConclusionRow> = emptyList())

/** 差异图的最多列数（长文件按列取 |差值| 最大者压缩，控制内存）。 */
const val DIFF_MAP_MAX_COLS = 600

/** 时频差异图：NG − 参照（dB，底噪已夹底），行 = 频带（[edgesHz]），列均匀覆盖参照时间 [startSec, endSec]。 */
class DiffMap(val rows: Int, val cols: Int, val edgesHz: DoubleArray, val startSec: Double, val endSec: Double, val db: FloatArray) {
    operator fun get(c: Int, r: Int) = db[c * rows + r]
}

/** 对比图用的一对平均谱（参照 / NG），label 如"底噪段"。 */
class SpecPair(val label: String, val ref: AvgSpectrum, val ng: AvgSpectrum)

data class CompareReport(
    val alignment: Alignment, val similarity: Float?, val findings: List<Finding>, val notes: List<String>, val conclusion: Conclusion,
    val diffMap: DiffMap? = null, val spectra: List<SpecPair> = emptyList(),
    val wave: WaveDelta? = null, val diffImage: DiffImage? = null,
)

/** 按列压缩到不超过 [DIFF_MAP_MAX_COLS] 列，每个输出列取绝对值最大的差值（短促差异不会被平均掉）。 */
internal fun diffMapOf(rows: Int, cols: Int, edges: DoubleArray, startSec: Double, endSec: Double, d: FloatArray): DiffMap {
    val step = (cols + DIFF_MAP_MAX_COLS - 1) / DIFF_MAP_MAX_COLS
    val oc = (cols + step - 1) / step
    val out = FloatArray(oc * rows)
    for (o in 0 until oc) for (r in 0 until rows) {
        var best = 0f
        for (c in o * step until minOf(cols, (o + 1) * step)) { val v = d[c * rows + r]; if (!v.isNaN() && abs(v) > abs(best)) best = v }
        out[o * rows + r] = best
    }
    return DiffMap(rows, oc, edges, startSec, endSec, out)
}

/** 时频差异最多列出的条数（按严重度取前几条），其余只在 notes 里给出数量。 */
const val MAX_TF_FINDINGS = 20
/** 重叠短于此（秒）视为没有重叠。 */
private const val MIN_OVERLAP_SEC = 0.2
private const val IMPULSE_NOMINAL_DB = 20f
private const val DROPOUT_NOMINAL_DB = -20f
private const val IMPULSE_MATCH_SEC = 0.05
/** NG 有效段减底噪时要求的最低信噪比；更低时信号埋在底噪里，测不准，不比较该频带。 */
private const val NG_MIN_SNR_DB = 3f

private fun log2(x: Double) = ln(x) / ln(2.0)

/** 严重度 = |Δ| × (1 + log2(1 + 时长/0.1 s)) × (1 + log2(1 + 倍频程宽))，缺项按 1 计。 */
fun score(deltaDb: Float, durSec: Double?, octaves: Double?): Float {
    val d = if (durSec == null || durSec <= 0) 1.0 else 1 + log2(1 + durSec / 0.1)
    val o = if (octaves == null || octaves <= 0) 1.0 else 1 + log2(1 + octaves)
    return (abs(deltaDb) * d * o).toFloat()
}

private fun f(fmt: String, vararg a: Any) = String.format(Locale.US, fmt, *a)

private fun kHz(hz: Double): String = f("%.1f", hz / 1000).removeSuffix(".0")

fun fmtFreq(lo: Double, hi: Double): String =
    when {
        lo >= 1000 -> "${kHz(lo)}–${kHz(hi)} kHz"
        hi >= 1000 -> f("%.0f Hz–", lo) + "${kHz(hi)} kHz"
        else -> f("%.0f–%.0f Hz", lo, hi)
    }

private fun fmtTime(r: TimeRange) = f("%.2f–%.2f s", r.startSec, r.endSec)

private fun regionLabel(r: Region) = when (r) { Region.ACTIVE -> "有效信号段"; Region.NOISE -> "底噪段"; Region.ALL -> "全段" }

private fun shapeLabel(s: Shape) = when (s) {
    Shape.NARROW_SUSTAINED -> "窄带持续"; Shape.BROAD_SHORT -> "宽带短时"; Shape.BROAD_SUSTAINED -> "宽带持续"
    Shape.MISSING -> "缺失"; Shape.OTHER -> "局部"
}

private fun hiLo(d: Float) = if (d > 0) "高" else "低"

private fun List<TimeRange>.total() = sumOf { it.length }

private fun overlapLen(list: List<TimeRange>, a: Double, b: Double) = list.clipTo(a, b).total()

/** 一个频带差异：频率范围 + NG 相对参照中值的差（合并的相邻频带取绝对值最大者）。 */
private class BandHit(val lo: Double, val hi: Double, val delta: Float)

/** NG 电平超出范围 ≥ [thr] 的频带，相邻同号合并；[level] 返回 null 表示该频带 NG 测不准，跳过。 */
private fun bandHits(ranges: List<BandRange>, thr: Float, level: (Double, Double) -> Float?): List<BandHit> {
    val out = ArrayList<BandHit>()
    var lastIdx = -2
    ranges.forEachIndexed { i, b ->
        val v = level(b.loHz, b.hiHz) ?: return@forEachIndexed
        val ex = when { v > b.hi -> v - b.hi; v < b.lo -> v - b.lo; else -> 0f }
        if (abs(ex) < thr) return@forEachIndexed
        val d = v - (b.lo + b.hi) / 2
        val prev = out.lastOrNull()
        if (prev != null && lastIdx == i - 1 && (prev.delta > 0) == (d > 0)) {
            out[out.size - 1] = BandHit(prev.lo, b.hiHz, if (abs(d) > abs(prev.delta)) d else prev.delta)
        } else out += BandHit(b.loHz, b.hiHz, d)
        lastIdx = i
    }
    return out
}

/** 参照时频格每行在底噪段（两端各让 0.05 s）的平均功率（dB）；底噪段不足 10 列返回 null。 */
private fun rowNoiseFloor(g: TfGrid, noise: List<TimeRange>, rows: Int): FloatArray? {
    val cols = (0 until g.cols).filter { c -> val t = g.colTimesSec[c]; noise.any { t >= it.startSec + 0.05 && t <= it.endSec - 0.05 } }
    if (cols.size < 10) return null
    return FloatArray(rows) { r ->
        val v = cols.map { g[it, r] }.filter { !it.isNaN() }
        if (v.isEmpty()) Float.NaN else powToDb(v.sumOf { dbToPow(it) } / v.size)
    }
}

/**
 * 参照（[ref] 的指纹 + 参照文件本身）与 NG 对比。调用方负责指纹（进度前 40%）；这里报告 0.4 → 1.0。
 * 能可靠对齐时：有效 / 底噪段按延时从参照映射到 NG，做时频格逐点比较；对不齐时只用各自的分区做统计比较。
 * [refSrc] = null（金样组，没有音频）时只用 [Reference.envelope] 对齐，部分重叠时不重算参照统计。
 */
fun compare(
    ref: Reference, refSrc: ChannelSource?, refRate: Int, refFrames: Long,
    ng: ChannelSource, ngRate: Int, ngFrames: Long, sens: Sensitivity,
    onProgress: (Float) -> Unit = {}, checkCancel: () -> Unit = {},
): CompareReport {
    val fp = ref.fp
    val notes = ArrayList<String>()
    val group = ref.envelope != null
    if (group) notes += "参照：金样组（${ref.members} 个）"
    require(refSrc != null || group) { "没有参照音频时必须有参照包络" }
    // 采样率不同时只比到较低奈奎斯特的 90%（避开该文件抗混叠滤波的滚降段）
    val maxHz = minOf(refRate, ngRate) / 2.0 * (if (refRate != ngRate) 0.9 else 1.0)
    if (refRate != ngRate) notes += "采样率不同，只比较 0–${kHz(maxHz)} kHz"
    var noOverlap = false
    onProgress(0.4f)
    val ngEnv = envelopeDb(ng, 0, ngFrames, ngRate, checkCancel = checkCancel)
    val al = if (refSrc != null) align(refSrc, refRate, refFrames, fp.partition.active, ng, ngRate, ngFrames, checkCancel = checkCancel)
        else alignEnvelopes(ref.envelope!!, fp.partition.active, ngEnv, checkCancel = checkCancel)
    onProgress(0.6f)
    val ngDur = ngFrames.toDouble() / ngRate
    val ngPart = partition(ngEnv)
    val findings = ArrayList<Finding>()
    var similarity: Float? = null
    var diffMap: DiffMap? = null
    var diffImage: DiffImage? = null
    var tfBoxes: List<Pair<DiffBox, TfGrid>> = emptyList()

    // —— 比较范围（参照时间）与 NG 分区 ——
    var ovS = fp.startSec; var ovE = fp.endSec
    val ngAct: List<TimeRange>; val ngNoi: List<TimeRange>; val ngS: Double; val ngE: Double
    if (al.reliable) {
        val g = fp.grid
        val ngT = DoubleArray(g.cols) { al.toNg(g.colTimesSec[it]) }
        val valid = (0 until g.cols).filter { ngT[it] >= 0 && ngT[it] < ngDur }
        if (valid.size * GRID_HOP_SEC < MIN_OVERLAP_SEC) {
            ovE = ovS; noOverlap = true
            notes += "参照选区在 NG 中没有重叠部分，未做比较"
        } else {
            val c0 = valid.first(); val c1 = valid.last()
            ovS = maxOf(fp.startSec, g.colTimesSec[c0] - GRID_HOP_SEC / 2)
            ovE = minOf(fp.endSec, g.colTimesSec[c1] + GRID_HOP_SEC / 2)
            val uncovered = (fp.endSec - fp.startSec) - (ovE - ovS)
            if (uncovered >= 0.5) notes += f("参照有 %.1f s 在 NG 中未重叠，未重叠部分不参与比较", uncovered)
            val rows = (0 until g.rows).count { g.bandEdgesHz[it + 1] <= maxHz + 1e-6 }
            if (rows > 0) {
                val edges = g.bandEdgesHz.copyOf(rows + 1)
                val nc = c1 - c0 + 1
                val times = g.colTimesSec.copyOfRange(c0, c1 + 1)
                val refSub = TfGrid(rows, nc, edges, times, FloatArray(nc * rows) { g[c0 + it / rows, it % rows] })
                val rg = ref.grid(sens.marginDb)
                val rgSub = RangeGrid(rows, nc,
                    FloatArray(nc * rows) { rg.lo[(c0 + it / rows) * rg.rows + it % rows] },
                    FloatArray(nc * rows) { rg.hi[(c0 + it / rows) * rg.rows + it % rows] })
                val ngGrid = tfGrid(ng, ngRate, ngFrames, DoubleArray(nc) { ngT[c0 + it] }, edges, FP_GRID_N, times, checkCancel)
                // 底噪格子是单帧估计，dB 值有很重的下尾（随机深谷）：两边都从下方夹到该行参照底噪的平均功率，
                // 深谷不再被当成"缺失"或"NG 高"；真正缺失的信号会落到底噪，仍远低于参照信号
                val floor = rowNoiseFloor(g, fp.partition.noise, rows)
                val (rgUse, ngUse) = if (floor == null) rgSub to ngGrid else {
                    val lo = FloatArray(nc * rows) { maxOf(rgSub.lo[it], floor[it % rows] - sens.marginDb) }
                    val hi = FloatArray(nc * rows) { maxOf(rgSub.hi[it], floor[it % rows] + sens.marginDb) }
                    RangeGrid(rows, nc, lo, hi) to TfGrid(rows, nc, edges, times, FloatArray(nc * rows) { maxOf(ngGrid.db[it], floor[it % rows]) })
                }
                val refClamped = if (floor == null) refSub else TfGrid(rows, nc, edges, times, FloatArray(nc * rows) { maxOf(refSub.db[it], floor[it % rows]) })
                similarity = blockSsim(refClamped, ngUse).takeIf { !it.isNaN() }
                val diff = FloatArray(nc * rows) { ngUse.db[it] - refClamped.db[it] }
                val t0 = times.first() - GRID_HOP_SEC / 2; val t1 = times.last() + GRID_HOP_SEC / 2
                diffMap = diffMapOf(rows, nc, edges, t0, t1, diff)
                diffImage = diffImageOf(rows, nc, edges, t0, t1, diff, maxHz)
                tfBoxes = diffBoxes(rgUse, ngUse, edges, fp.rate.toDouble() / FP_GRID_N, sens.tfDb).map { it to refSub }
            }
        }
        fun map(list: List<TimeRange>) = list.clipTo(ovS, ovE)
            .map { TimeRange(al.toNg(it.startSec).coerceIn(0.0, ngDur), al.toNg(it.endSec).coerceIn(0.0, ngDur)) }
            .filter { it.endSec > it.startSec }
        // NG 底噪段 = 参照底噪段映射过来，再去掉 NG 自己高于底噪的部分（咔嗒、断续处的异常等），否则这些会混进底噪谱
        ngAct = map(fp.partition.active); ngNoi = intersect(map(fp.partition.noise), ngPart.noise)
        ngS = al.toNg(ovS).coerceIn(0.0, ngDur); ngE = al.toNg(ovE).coerceIn(0.0, ngDur)
    } else {
        notes += "两段录音无法可靠对齐，只做了统计比较"
        ngAct = ngPart.active; ngNoi = ngPart.noise; ngS = 0.0; ngE = ngDur
    }
    checkCancel()
    onProgress(0.8f)

    // —— 参照侧：部分重叠时只用重叠部分重新统计 ——
    val refAct = fp.partition.active.clipTo(ovS, ovE); val refNoi = fp.partition.noise.clipTo(ovS, ovE)
    val partial = ovS > fp.startSec + 0.05 || ovE < fp.endSec - 0.05
    // 金样组没有音频，部分重叠时不能只取重叠部分重算：有效信号段频带（随重叠位置变化大）不比，整体电平也不比
    val skipActiveBands = partial && refSrc == null
    if (skipActiveBands) notes += "部分重叠：有效信号段频带未比较"
    val refA: AvgSpectrum?; val refN: AvgSpectrum?; val refWave: WaveStats; val refWaveStart: Double
    if (partial && refSrc != null) {
        refA = regionSpectrum(refSrc, refRate, refFrames, refAct, checkCancel = checkCancel)
        refN = regionSpectrum(refSrc, refRate, refFrames, guardNoise(refNoi), checkCancel = checkCancel)
        val sf = (ovS * refRate).toLong(); val ef = maxOf(sf, (ovE * refRate).toLong())
        refWave = waveStats(refSrc, refRate, sf, ef, refAct.map { TimeRange(it.startSec - ovS, it.endSec - ovS) }, fp.partition.floorDb, checkCancel)
        refWaveStart = ovS
    } else {
        refA = ref.activeSpec; refN = ref.noiseSpec; refWave = ref.wave; refWaveStart = fp.startSec
    }
    fun bands(r: Region) = if (partial && refSrc != null) specBandRanges(refA, refN, r, sens.marginDb, maxHz) else ref.bands(r, sens.marginDb, maxHz)

    // —— NG 侧统计 ——
    val ngA = regionSpectrum(ng, ngRate, ngFrames, ngAct, checkCancel = checkCancel)
    val ngN = regionSpectrum(ng, ngRate, ngFrames, guardNoise(ngNoi), checkCancel = checkCancel)
    val actDur = (if (al.reliable) refAct else ngAct).total()
    val noiDur = (if (al.reliable) refNoi else ngNoi).total()

    // 新窄带峰（底噪段、有效段各找一次，同频的合并）
    class Peak(val p: NewPeak, var region: Region)
    val peaks = ArrayList<Peak>()
    fun addPeaks(list: List<NewPeak>, region: Region, binHz: Double) {
        for (p in list) {
            val same = peaks.firstOrNull { abs(it.p.hz - p.hz) <= 3 * binHz }
            if (same != null) { if (same.region != region) same.region = Region.ALL } else peaks += Peak(p, region)
        }
    }
    if (refN != null && ngN != null) addPeaks(newPeaks(refN, ngN, maxHz), Region.NOISE, ngN.binHz)
    if (refA != null && ngA != null) addPeaks(newPeaks(refA, ngA, maxHz), Region.ACTIVE, ngA.binHz)

    // 时频格差异区域（同一窄带干扰可能被有效信号边沿切成几段，峰频率标注到每一段，峰本身不再单独列出）
    val absorbed = HashSet<Peak>()
    for ((b, grid) in tfBoxes) {
        val t = TimeRange(grid.colTimesSec[b.col0] - GRID_HOP_SEC / 2, grid.colTimesSec[b.col1] + GRID_HOP_SEC / 2)
        val fr = grid.bandEdgesHz[b.row0] to grid.bandEdgesHz[b.row1 + 1]
        val sign = if (b.meanDb > 0) 1 else -1
        val delta = b.meanDb + sign * sens.marginDb
        val fa = overlapLen(fp.partition.active, t.startSec, t.endSec) / t.length
        val fn = overlapLen(fp.partition.noise, t.startSec, t.endSec) / t.length
        val region = when { fa >= 0.95 -> Region.ACTIVE; fn >= 0.95 -> Region.NOISE; else -> Region.ALL }
        var freqText = fmtFreq(fr.first, fr.second)
        if (b.shape == Shape.NARROW_SUSTAINED && delta > 0) {
            peaks.filter { it.p.hz >= fr.first && it.p.hz <= fr.second }.maxByOrNull { it.p.ngDb - it.p.refDb }?.let {
                freqText += f("（%.1f Hz 窄带峰）", it.p.hz); absorbed += it
            }
        }
        val text = "${fmtTime(t)}，$freqText，NG ${hiLo(delta)} ${f("%.0f", abs(delta))} dB（${regionLabel(region)}，${shapeLabel(b.shape)}）"
        findings += Finding(Source.TF, region, Kind.TF, t, fr, delta, b.shape,
            score(delta, t.length, log2(fr.second / fr.first)), text)
    }

    // FFT 频带
    // 不超过 2 个倍频程、里面有新窄带峰的频带差异就是那个峰（如 50 Hz 哼声），归为窄带干扰
    fun peakIn(lo: Double, hi: Double) = peaks.filter { it.p.hz >= lo && it.p.hz <= hi && hi / lo <= 4.0 }.maxByOrNull { it.p.ngDb - it.p.refDb }
    if (ngN != null) for (h in bandHits(bands(Region.NOISE), sens.bandDb) { lo, hi -> bandLevel(ngN, lo, hi) }) {
        val pk = if (h.delta > 0) peakIn(h.lo, h.hi) else null
        findings += Finding(Source.FFT, Region.NOISE, if (pk != null) Kind.NEW_PEAK else Kind.BAND, null, h.lo to h.hi, h.delta, null,
            score(h.delta, noiDur, log2(h.hi / h.lo)),
            "底噪段 ${fmtFreq(h.lo, h.hi)} ${hiLo(h.delta)} ${f("%.0f", abs(h.delta))} dB" + (pk?.let { f("（%.1f Hz 窄带峰）", it.p.hz) } ?: ""))
    }
    if (ngA != null && !skipActiveBands) {
        val subtract = refN != null && ngN != null
        for (h in bandHits(bands(Region.ACTIVE), sens.bandDb) { lo, hi ->
            val a = bandLevel(ngA, lo, hi)
            if (subtract) signalLevel(a, bandLevel(ngN!!, lo, hi), NG_MIN_SNR_DB) else a
        }) {
            findings += Finding(Source.FFT, Region.ACTIVE, Kind.BAND, null, h.lo to h.hi, h.delta, null,
                score(h.delta, actDur, log2(h.hi / h.lo)), "有效信号段 ${fmtFreq(h.lo, h.hi)} ${hiLo(h.delta)} ${f("%.0f", abs(h.delta))} dB")
        }
    }
    for (pk in peaks - absorbed) {
        val d = pk.p.ngDb - pk.p.refDb
        val dur = when (pk.region) { Region.NOISE -> noiDur; Region.ACTIVE -> actDur; Region.ALL -> noiDur + actDur }
        findings += Finding(Source.FFT, pk.region, Kind.NEW_PEAK, null, pk.p.hz to pk.p.hz, d, null,
            score(d, dur, null), f("出现 %.1f Hz 窄带峰（比基准高 %.0f dB）", pk.p.hz, d))
    }

    // 波形统计
    val ngSF = (ngS * ngRate).toLong(); val ngEF = maxOf(ngSF, (ngE * ngRate).toLong())
    val ngWave = waveStats(ng, ngRate, ngSF, ngEF, ngAct.map { TimeRange(it.startSec - ngS, it.endSec - ngS) }, ngPart.floorDb, checkCancel)
    // NG 时间 → 参照时间：按所在分段的延时（时钟漂移时比全局延时准）
    fun toRef(ngAbs: Double): Double {
        val g = ngAbs - al.delaySec
        val p = al.pieces.firstOrNull { g >= it.refRange.startSec && g <= it.refRange.endSec }
        return ngAbs - (p?.delaySec ?: al.delaySec)
    }
    fun timeText(ngAbs: Double) = if (al.reliable) f("%.2f s", toRef(ngAbs)) else f("NG %.2f s", ngAbs)
    val compDur = if (al.reliable) ovE - ovS else ngE - ngS
    // 削波：参照没有削波时 NG ≥ 10 点才报；参照本身有削波时 NG 要多出至少同样多（且 ≥ 50 点），
    // 两段正常录音因噪声不同而相差几十点不算差异
    val clips = ngWave.clipCount - refWave.clipCount
    val clipMin = if (refWave.clipCount == 0L) 10L else maxOf(50L, refWave.clipCount)
    if (clips >= clipMin) {
        val d = ngWave.peakDb - refWave.peakDb
        findings += Finding(Source.WAVE, Region.ALL, Kind.CLIP, null, null, d, null,
            score(maxOf(abs(d), IMPULSE_NOMINAL_DB), clips.toDouble() / ngRate, null), "削波 $clips 点")
    }
    val refDrops = refWave.dropouts.map { TimeRange(it.startSec + refWaveStart, it.endSec + refWaveStart) }
    // 对不齐时无法逐个配对：只报比基准多出的个数
    val ngDrops = ngWave.dropouts.map { TimeRange(it.startSec + ngS, it.endSec + ngS) }
    val newDrops = if (!al.reliable) ngDrops.drop(refDrops.size)
        else ngDrops.filter { d -> refDrops.none { it.startSec < toRef(d.endSec) && it.endSec > toRef(d.startSec) } }
    if (newDrops.isNotEmpty()) {
        val first = newDrops.first()
        val rt = if (al.reliable) TimeRange(toRef(first.startSec), toRef(first.endSec)) else null
        val span = "${timeText(first.startSec).removeSuffix(" s")}–${f("%.2f", if (al.reliable) toRef(first.endSec) else first.endSec)} s"
        val text = if (newDrops.size == 1) "有效信号中断 $span" else "有效信号中断 ${newDrops.size} 处（首个 $span）"
        findings += Finding(Source.WAVE, Region.ACTIVE, Kind.DROPOUT, rt, null, DROPOUT_NOMINAL_DB, null,
            score(DROPOUT_NOMINAL_DB, newDrops.total(), null), text)
    }
    val refImp = refWave.impulses.map { it + refWaveStart }
    val ngImp = ngWave.impulses.map { it + ngS }
    val newImp = if (!al.reliable) ngImp.drop(refImp.size)
        else ngImp.filter { t -> refImp.none { abs(it - toRef(t)) < IMPULSE_MATCH_SEC } }
    if (newImp.isNotEmpty()) {
        val t0 = newImp.first()
        val rt = if (al.reliable) TimeRange(toRef(t0), toRef(t0) + 0.01) else null
        val region = if (al.reliable && overlapLen(fp.partition.active, rt!!.startSec, rt.endSec) > 0) Region.ACTIVE else Region.NOISE
        findings += Finding(Source.WAVE, region, Kind.IMPULSE, rt, null, IMPULSE_NOMINAL_DB, null,
            score(IMPULSE_NOMINAL_DB, newImp.size * 0.01, null), "脉冲 ${newImp.size} 处（首个 ${timeText(t0)}）")
    }
    // 金样组的整体电平有正常波动 levelTolDb：超出波动的部分才算差异（保留符号）
    val dlRaw = ngWave.rmsDb - refWave.rmsDb
    val dl = if (abs(dlRaw) <= ref.levelTolDb) 0f else dlRaw - kotlin.math.sign(dlRaw) * ref.levelTolDb
    if (!skipActiveBands && abs(dl) >= sens.bandDb && refWave.rmsDb > ENV_FLOOR_DB + 1 && ngWave.rmsDb > ENV_FLOOR_DB + 1) {
        findings += Finding(Source.WAVE, Region.ALL, Kind.LEVEL, null, null, dl, null,
            score(dl, compDur, null), "整体电平${hiLo(dl)} ${f("%.1f", abs(dl))} dB")
    }

    // 底噪整体升高时，有效段里没被信号盖住的频带也会出现零碎的"NG 高"区域：
    // 落在底噪段已升高的频带内、又没有窄带峰的，归为底噪偏大（不再报成单频干扰 / 杂音）
    val noiseRises = findings.filter { it.kind == Kind.BAND && it.region == Region.NOISE && it.deltaDb > 0 }.mapNotNull { it.freq }
    for (i in findings.indices) {
        val x = findings[i]; val fr = x.freq ?: continue
        if (x.kind == Kind.TF && x.deltaDb > 0 && x.shape != Shape.BROAD_SHORT && !x.text.contains("窄带峰") &&
            noiseRises.any { fr.first >= it.first / 1.26 && fr.second <= it.second * 1.26 }) findings[i] = x.copy(kind = Kind.NOISE_RISE)
    }

    // 信号突然中断时边沿会有宽带咔嗒：紧挨着（±50 ms）缺失区域或波形中断的宽带短时区域算作中断的一部分
    if (al.reliable) {
        val gaps = findings.filter { it.refTime != null && (it.kind == Kind.DROPOUT || it.shape == Shape.MISSING) }.map { it.refTime!! } +
            newDrops.map { TimeRange(toRef(it.startSec), toRef(it.endSec)) }
        for (i in findings.indices) {
            val x = findings[i]; val t = x.refTime ?: continue
            if (x.kind == Kind.TF && x.shape == Shape.BROAD_SHORT && gaps.any { t.startSec < it.endSec + 0.05 && t.endSec > it.startSec - 0.05 })
                findings[i] = x.copy(kind = Kind.DROPOUT, text = x.text.removeSuffix("）") + "，中断边沿）")
        }
    }

    val tf = findings.filter { it.source == Source.TF }
    if (tf.size > MAX_TF_FINDINGS) {
        val drop = tf.sortedByDescending { it.score }.drop(MAX_TF_FINDINGS).toHashSet()
        findings.removeAll { it in drop }
        notes += "另有 ${drop.size} 处较小的时频差异未列出"
    }
    val sorted = findings.sortedByDescending { it.score }
    onProgress(1f)
    val conclusion = if (noOverlap) Conclusion(Verdict.NONE, "结论：参照选区与 NG 没有重叠部分，未做比较。")
        else conclude(sorted, al.reliable, sens)
    val spectra = buildList {
        if (refN != null && ngN != null) add(SpecPair("底噪段", refN, ngN))
        if (refA != null && ngA != null) add(SpecPair("有效信号段", refA, ngA))
    }
    return CompareReport(al, if (al.reliable) similarity else null, if (noOverlap) emptyList() else sorted, notes, conclusion,
        if (al.reliable && !noOverlap) diffMap else null, spectra,
        WaveDelta(ngWave.rmsDb - refWave.rmsDb, ngWave.clipCount - refWave.clipCount, newDrops.size, newImp.size),
        if (al.reliable && !noOverlap) diffImage else null)
}

/** 两组时间段的交集。 */
internal fun intersect(a: List<TimeRange>, b: List<TimeRange>): List<TimeRange> =
    a.flatMap { x -> b.clipTo(x.startSec, x.endSec) }.sortedBy { it.startSec }

/** 表格"位置"列：FFT 给段落 + 频率，其余给时间 + 频率。 */
private fun whereText(x: Finding): String {
    val parts = ArrayList<String>()
    if (x.source == Source.FFT) parts += regionLabel(x.region)
    x.refTime?.let { parts += fmtTime(it) }
    x.freq?.let { (lo, hi) -> parts += if (hi - lo < 1e-6) f("%.1f Hz", lo) else fmtFreq(lo, hi) }
    Regex("""([0-9.]+ Hz) 窄带峰""").find(x.text)?.let { if (x.freq?.let { (lo, hi) -> hi - lo > 1e-6 } == true) parts += it.groupValues[1] + " 峰" }
    return parts.joinToString("，").ifEmpty { "全段" }
}

/** 表格"差异"列：dB 差；削波 / 脉冲 / 中断给个数。 */
private fun diffText(x: Finding): String =
    if (x.source == Source.WAVE && x.kind != Kind.LEVEL) Regex("""\d+ (点|处)""").find(x.text)?.value ?: "1 处"
    else f("%+.0f dB", x.deltaDb)

/** 结论分组：同一个问题的不同说法（窄带峰 / 单频干扰）算一组。 */
private fun categoryGroup(x: Finding): String = when (val c = category(x)) { "出现窄带干扰", "持续单频干扰" -> "narrow"; else -> c }

/** 结论里的问题类别（通俗名称）。 */
fun category(x: Finding): String = when (x.kind) {
    Kind.BAND -> when (x.region) {
        Region.NOISE -> if (x.deltaDb > 0) "底噪偏大" else "底噪偏小"
        Region.ACTIVE -> if (x.deltaDb > 0) "频响偏高" else "频响偏低"
        Region.ALL -> if (x.deltaDb > 0) "频谱偏高" else "频谱偏低"
    }
    Kind.NEW_PEAK -> "出现窄带干扰"
    Kind.TF -> when {
        x.deltaDb < 0 || x.shape == Shape.MISSING -> "信号缺失或中断"
        x.shape == Shape.NARROW_SUSTAINED -> "持续单频干扰"
        x.shape == Shape.BROAD_SHORT -> "突发脉冲 / 杂音"
        x.shape == Shape.BROAD_SUSTAINED -> "底噪偏大" // 宽带持续升高 = 底噪（有效段里是信号下面的底噪）
        else -> "杂音"
    }
    Kind.IMPULSE -> "突发脉冲 / 杂音"
    Kind.DROPOUT -> "信号缺失或中断"
    Kind.CLIP -> "削波失真"
    Kind.LEVEL -> if (x.deltaDb > 0) "整体电平偏高" else "整体电平偏低"
    Kind.NOISE_RISE -> "底噪偏大"
}

private const val UNALIGNED_WARNING = "注意：两段录音无法可靠对齐，结论只基于统计比较，仅供参考。"

/**
 * 对比结论。判定：有削波 / 中断，或任一发现 |Δ| ≥ tfDb（与总结行"重要 N 条"一致）→ 有明显差异；
 * 有 |Δ| ≥ bandDb 的发现 → 有轻微差异；否则未发现明显差异。
 * 按问题类别分组（窄带峰与单频干扰算同一组），组按最高分排序："主要问题"是第一组，"其次"最多再列 2 组；
 * 每组用一条代表性发现说明，优先 FFT / 波形的汇总（如"有效信号中断 2 处"），没有时取该组最高分的时频区域。
 */
fun conclude(findings: List<Finding>, reliable: Boolean, sens: Sensitivity): Conclusion {
    val sorted = findings.sortedByDescending { it.score }
    val top = sorted.firstOrNull()
    val verdict = when {
        top == null -> Verdict.SAME
        sorted.any { it.kind == Kind.CLIP || it.kind == Kind.DROPOUT || abs(it.deltaDb) >= sens.tfDb } -> Verdict.DIFFERENT
        sorted.any { abs(it.deltaDb) >= sens.bandDb } -> Verdict.MINOR
        else -> Verdict.SAME
    }
    val sb = StringBuilder()
    val rows = ArrayList<ConclusionRow>()
    if (verdict == Verdict.SAME || top == null) {
        sb.append("结论：未发现明显差异（灵敏度：${sens.label}）。")
    } else {
        val groups = sorted.groupBy { categoryGroup(it) }.values.sortedByDescending { g -> g.maxOf { it.score } }
            .filter { g -> g.any { abs(it.deltaDb) >= sens.bandDb || it.kind == Kind.CLIP || it.kind == Kind.DROPOUT } }
        val reps = groups.map { g -> g.firstOrNull { it.source != Source.TF } ?: g.first() }
        val main = reps.first()
        sb.append("结论：${verdict.label}。主要问题：${category(main)}（${main.text}）。")
        rows += groups.zip(reps).take(8).map { (g, x) -> ConclusionRow(category(x), whereText(x), diffText(x), x.source, g.size) }
        val picked = reps.drop(1).take(2)
        if (picked.isNotEmpty()) sb.append("其次：").append(picked.joinToString("；") { "${category(it)}（${it.text}）" }).append("。")
    }
    if (!reliable) sb.append(UNALIGNED_WARNING)
    return Conclusion(verdict, sb.toString(), rows)
}
