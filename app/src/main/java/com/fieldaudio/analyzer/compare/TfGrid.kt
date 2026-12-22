package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.ChannelSource
import com.fieldaudio.analyzer.dsp.RealFft
import com.fieldaudio.analyzer.dsp.WindowType
import com.fieldaudio.analyzer.dsp.makeWindow
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/** 对比网格的时间步长（秒）。 */
const val GRID_HOP_SEC = 0.02
const val GRID_BANDS = 96
const val GRID_MIN_HZ = 20.0
private const val GRID_FLOOR_DB = -160f

/** 频带 × 时间的 dB 网格。db[c * rows + r]；行 r 对应 [bandEdgesHz[r], bandEdgesHz[r+1])；colTimesSec 为参照时间轴。 */
class TfGrid(val rows: Int, val cols: Int, val bandEdgesHz: DoubleArray, val colTimesSec: DoubleArray, val db: FloatArray) {
    operator fun get(c: Int, r: Int) = db[c * rows + r]
}

/**
 * 频带边界：从 [GRID_MIN_HZ] 到 [maxHz] 按对数分成约 [bands] 份，但每带至少 [binHz] 宽
 * （低频处对数带比 FFT 频点还窄时改为一个频点一带，避免虚假分辨率）。
 */
fun bandEdges(maxHz: Double, binHz: Double, bands: Int = GRID_BANDS): DoubleArray {
    val q = (maxHz / GRID_MIN_HZ).pow(1.0 / bands)
    val e = ArrayList<Double>()
    var f = GRID_MIN_HZ
    e += f
    while (f < maxHz - 1e-9) {
        f = minOf(maxHz, maxOf(f * q, f + binHz))
        e += f
    }
    return e.toDoubleArray()
}

/**
 * 每个时间点取以它为中心的 [n] 点 Blackman-Harris 窗 FFT，频带内功率求和（按等效噪声带宽归一，单频读数与平均谱一致）转 dB。
 * 中心超出文件的列为 NaN。[refTimesSec] 记入结果的时间轴（NG 侧传参照时间）。
 */
fun tfGrid(
    src: ChannelSource, rate: Int, frames: Long, sampleTimesSec: DoubleArray, edges: DoubleArray,
    n: Int = 2048, refTimesSec: DoubleArray = sampleTimesSec, checkCancel: () -> Unit = {},
): TfGrid {
    val rows = edges.size - 1
    val cols = sampleTimesSec.size
    val win = makeWindow(WindowType.BLACKMAN_HARRIS, n)
    val sumW = win.sumOf { it.toDouble() }
    val enbw = n * win.sumOf { it.toDouble() * it } / (sumW * sumW)
    val scale = 4.0 / (sumW * sumW) / enbw
    val binHz = rate.toDouble() / n
    // 每个频带包含的频点范围；没有频点中心落在带内时取最近的频点
    val k0 = IntArray(rows); val k1 = IntArray(rows)
    for (r in 0 until rows) {
        val a = kotlin.math.ceil(edges[r] / binHz).toInt(); val b = kotlin.math.ceil(edges[r + 1] / binHz).toInt() - 1
        if (b >= a) { k0[r] = a; k1[r] = b } else { val k = Math.round((edges[r] + edges[r + 1]) / 2 / binHz).toInt(); k0[r] = k; k1[r] = k }
        k0[r] = k0[r].coerceIn(0, n / 2); k1[r] = k1[r].coerceIn(0, n / 2)
    }
    val fft = RealFft(n)
    val buf = FloatArray(n); val pow = FloatArray(n / 2 + 1)
    val db = FloatArray(rows * cols)
    for (c in 0 until cols) {
        if (c and 31 == 0) checkCancel()
        val center = (sampleTimesSec[c] * rate).roundToLong()
        if (center < 0 || center >= frames) { db.fill(Float.NaN, c * rows, (c + 1) * rows); continue }
        val start = center - n / 2
        buf.fill(0f)
        val s = maxOf(0L, start); val e = minOf(frames, start + n)
        if (e > s) {
            val tmp = FloatArray((e - s).toInt())
            val got = src.read(s, tmp.size, tmp)
            System.arraycopy(tmp, 0, buf, (s - start).toInt(), got)
        }
        for (i in 0 until n) buf[i] *= win[i]
        fft.magnitudeSquared(buf, pow)
        for (r in 0 until rows) {
            var p = 0.0
            for (k in k0[r]..k1[r]) p += pow[k]
            p *= scale
            db[c * rows + r] = if (p <= 1e-16) GRID_FLOOR_DB else maxOf(GRID_FLOOR_DB, (10 * log10(p)).toFloat())
        }
    }
    return TfGrid(rows, cols, edges, refTimesSec, db)
}

/** 每格的正常范围 [lo, hi]。 */
class RangeGrid(val rows: Int, val cols: Int, val lo: FloatArray, val hi: FloatArray)

/** 单个参照：范围 = 参照值 ± [marginDb]。 */
fun rangeOf(single: TfGrid, marginDb: Float): RangeGrid =
    RangeGrid(single.rows, single.cols, FloatArray(single.db.size) { single.db[it] - marginDb }, FloatArray(single.db.size) { single.db[it] + marginDb })

enum class Shape { NARROW_SUSTAINED, BROAD_SHORT, BROAD_SUSTAINED, MISSING, OTHER }

/** 差异区域：列 [col0, col1]、行 [row0, row1]；meanDb / maxDb 为超出正常范围的量（缺失为负）。 */
data class DiffBox(val col0: Int, val col1: Int, val row0: Int, val row1: Int, val meanDb: Float, val maxDb: Float, val cells: Int, val shape: Shape)

/**
 * 找出 NG 超出正常范围的区域：超出量 3×3 均值平滑后 |值| ≥ [thresholdDb] 的格子按 4 邻接连通（正负分开），
 * 区域的边界和数值取其中未平滑也超过阈值的格子（平滑只用来压掉单格随机起伏，不扩大区域）。
 * 形态：宽 ≤ 1/3 倍频程或 ≤ 10 个频点且时长 ≥ 0.3 s → 窄带持续；宽 ≥ 2 倍频程且 ≤ 0.1 s → 宽带短时；
 * 宽 ≥ 2 倍频程且 > 0.3 s → 宽带持续；负 → 缺失。
 */
fun diffBoxes(
    ref: RangeGrid, ng: TfGrid, edges: DoubleArray, binHz: Double, thresholdDb: Float,
    minCells: Int = 4, hopSec: Double = GRID_HOP_SEC,
): List<DiffBox> {
    val rows = minOf(ref.rows, ng.rows); val cols = minOf(ref.cols, ng.cols)
    fun idx(c: Int, r: Int) = c * rows + r
    val ex = FloatArray(rows * cols) { i ->
        val c = i / rows; val r = i % rows
        val v = ng[c, r]; val lo = ref.lo[c * ref.rows + r]; val hi = ref.hi[c * ref.rows + r]
        when { v.isNaN() || lo.isNaN() || hi.isNaN() -> Float.NaN; v > hi -> v - hi; v < lo -> v - lo; else -> 0f }
    }
    val sm = FloatArray(ex.size) { i ->
        val c = i / rows; val r = i % rows
        if (ex[i].isNaN()) return@FloatArray Float.NaN
        var s = 0f; var k = 0
        for (dc in -1..1) for (dr in -1..1) {
            val cc = c + dc; val rr = r + dr
            if (cc in 0 until cols && rr in 0 until rows) { val v = ex[idx(cc, rr)]; if (!v.isNaN()) { s += v; k++ } }
        }
        s / k
    }
    val seen = BooleanArray(ex.size)
    val out = ArrayList<DiffBox>()
    val stack = IntArray(ex.size)
    for (i in ex.indices) {
        if (seen[i] || sm[i].isNaN() || abs(sm[i]) < thresholdDb) continue
        val sign = sm[i] > 0
        var sp = 0; stack[sp++] = i; seen[i] = true
        val comp = ArrayList<Int>()
        while (sp > 0) {
            val j = stack[--sp]; comp += j
            val c = j / rows; val r = j % rows
            for ((dc, dr) in NEIGHBORS) {
                val cc = c + dc; val rr = r + dr
                if (cc !in 0 until cols || rr !in 0 until rows) continue
                val q = idx(cc, rr)
                if (!seen[q] && !sm[q].isNaN() && abs(sm[q]) >= thresholdDb && (sm[q] > 0) == sign) { seen[q] = true; stack[sp++] = q }
            }
        }
        if (comp.size < minCells) continue
        val core = comp.filter { !ex[it].isNaN() && abs(ex[it]) >= thresholdDb && (ex[it] > 0) == sign }.ifEmpty { comp }
        val c0 = core.minOf { it / rows }; val c1 = core.maxOf { it / rows }
        val r0 = core.minOf { it % rows }; val r1 = core.maxOf { it % rows }
        val mean = core.map { ex[it] }.average().toFloat()
        val max = core.map { ex[it] }.maxBy { abs(it) }
        val lo = edges[r0]; val hi = edges[minOf(r1 + 1, edges.size - 1)]
        val oct = ln(hi / lo) / ln(2.0)
        val dur = (c1 - c0 + 1) * hopSec
        val narrow = oct <= 1.0 / 3 || hi - lo <= 10 * binHz
        val shape = when {
            !sign -> Shape.MISSING
            narrow && dur >= 0.3 -> Shape.NARROW_SUSTAINED
            oct >= 2 && dur <= 0.1 + 1e-9 -> Shape.BROAD_SHORT
            oct >= 2 && dur > 0.3 -> Shape.BROAD_SUSTAINED
            else -> Shape.OTHER
        }
        out += DiffBox(c0, c1, r0, r1, mean, max, core.size, shape)
    }
    return out
}

private val NEIGHBORS = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

/** 块 SSIM：dB 截到 [-120, 0] 后归一化到 0..1，按 [block]×[block] 块计算后取平均；没有有效块返回 1。 */
fun blockSsim(a: TfGrid, b: TfGrid, block: Int = 8): Float {
    val rows = minOf(a.rows, b.rows); val cols = minOf(a.cols, b.cols)
    val c1 = 0.01 * 0.01; val c2 = 0.03 * 0.03
    fun norm(v: Float) = ((v.coerceIn(-120f, 0f) + 120f) / 120f).toDouble()
    var total = 0.0; var count = 0
    var c0 = 0
    while (c0 < cols) {
        var r0 = 0
        while (r0 < rows) {
            var n = 0; var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
            for (c in c0 until minOf(cols, c0 + block)) for (r in r0 until minOf(rows, r0 + block)) {
                val x = a[c, r]; val y = b[c, r]
                if (x.isNaN() || y.isNaN()) continue
                val u = norm(x); val v = norm(y)
                n++; sa += u; sb += v; saa += u * u; sbb += v * v; sab += u * v
            }
            if (n >= block * block / 2) {
                val ma = sa / n; val mb = sb / n
                val va = saa / n - ma * ma; val vb = sbb / n - mb * mb; val cov = sab / n - ma * mb
                total += ((2 * ma * mb + c1) * (2 * cov + c2)) / ((ma * ma + mb * mb + c1) * (va + vb + c2)); count++
            }
            r0 += block
        }
        c0 += block
    }
    return if (count == 0) 1f else (total / count).toFloat()
}
