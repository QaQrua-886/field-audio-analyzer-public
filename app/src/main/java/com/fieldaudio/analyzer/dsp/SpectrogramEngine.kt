package com.fieldaudio.analyzer.dsp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

data class SpecSettings(val n: Int = 2048, val window: WindowType = WindowType.DEFAULT)

/** 时频图图像。db[c * rows + r]，行 0 = 0 Hz；超出文件范围的列为 NaN。 */
class SpecImage(val columns: Int, val rows: Int, val db: FloatArray)

private const val MAX_ROWS = 1024
private const val MAX_BASE_COLUMNS = 32768
private const val PYRAMID_FACTOR = 4
private const val CHUNK_COLUMNS = 32

// 1 字节量化：-160..+20 dB，步长 180/255 ≈ 0.71 dB（增益调大后电平可能超过 0 dBFS）
private const val Q_MIN_DB = -160f
private const val Q_STEP = 180f / 255f
private val DEQUANT = FloatArray(256) { Q_MIN_DB + it * Q_STEP }

private fun quantize(power: Float): Byte {
    val db = powerToDb(power.toDouble())
    return ((db - Q_MIN_DB) / Q_STEP).roundToInt().coerceIn(0, 255).toByte()
}

/**
 * 频点 → 行的分组边界（长 rows+1，严格递增，首 0 尾 bins）。频点不多于行数时一行一个频点；
 * 否则低频段一行一个频点（保留 50 Hz 这类低频特征的全部分辨率），往上按几何级数合并，
 * 起始处每行宽度约 1 个频点，与 1:1 段平滑衔接。
 */
internal fun rowBoundaries(bins: Int, rows: Int): IntArray {
    if (bins <= rows) return IntArray(rows + 1) { it }
    // 1:1 段长度 k：最大的 k 使 k + ln(bins/k)/ln(1+1/k) ≤ rows
    var k = 1
    for (c in 1 until rows) {
        val logRows = ln(bins.toDouble() / c) / ln(1.0 + 1.0 / c)
        if (c + logRows <= rows) k = c else break
    }
    val out = IntArray(rows + 1)
    for (i in 0..k) out[i] = i
    val logRows = rows - k
    val q = (bins.toDouble() / k).pow(1.0 / logRows)
    for (i in 1 until logRows) {
        val want = (k * q.pow(i)).roundToInt()
        val r = k + i
        out[r] = want.coerceIn(out[r - 1] + 1, bins - (rows - r))
    }
    out[rows] = bins
    return out
}

/**
 * 后台计算整条声道的时频图缓存，并按需渲染可见范围。
 *
 * 基础跳步 hop = max(n/4, ceil(frameCount/32768))（取 n/4 的整数倍）；每个基础列 = 该段内所有 n/4 跳步子帧的
 * 逐频点最大值（缩小显示时短促脉冲不会漏掉）；频点多于 1024 时按最大值合并到 1024 行；1 字节量化存储；
 * 向上建每级合并 4 列的最大值金字塔。渲染时每列跨度 ≥ hop 用缓存，否则对可见范围按 n/4 跳步现算。
 *
 * 增益修改后调用 [invalidate]，设置改变（FFT 长度、窗函数）时新建引擎并 [cancel] 旧的。
 * 每次作废都增加代数号，旧任务的结果在写入前比对代数号，不会写入过期数据。
 */
class SpectrogramEngine(
    private val src: ChannelSource,
    val frameCount: Long,
    val sampleRate: Int,
    val settings: SpecSettings,
    private val scope: CoroutineScope,
) {
    private val n = settings.n
    private val subHop = n / 4
    private val bins = n / 2 + 1
    val rows = minOf(bins, MAX_ROWS)
    private val rowStart = rowBoundaries(bins, rows)
    val binHz = sampleRate.toDouble() / n

    val hop: Long = run {
        val minHop = maxOf(subHop.toLong(), (frameCount + MAX_BASE_COLUMNS - 1) / MAX_BASE_COLUMNS)
        (minHop + subHop - 1) / subHop * subHop
    }
    val baseColumns: Int = maxOf(1L, (frameCount + hop - 1) / hop).toInt()

    private val win = makeWindow(settings.window, n)
    private val scale = amplitudeScale(win)

    /** levels[0] 为基础列；levels[L] 每列合并 4^L 个基础列。列优先存储。 */
    private val levels: List<ByteArray>
    private val levelColumns: List<Int>

    private val lock = Any()
    private val done = BooleanArray(baseColumns)
    private var doneCount = 0
    private var generation = 0
    private var pyramidValid = false
    private var job: Job? = null

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    init {
        require(n in 512..8192 && n and (n - 1) == 0) { "时频图 FFT 长度必须是 512..8192 之间的 2 的幂" }
        val ls = ArrayList<ByteArray>(); val cs = ArrayList<Int>()
        var c = baseColumns
        while (true) {
            ls += ByteArray(c * rows); cs += c
            if (c <= 64) break
            c = (c + PYRAMID_FACTOR - 1) / PYRAMID_FACTOR
        }
        levels = ls; levelColumns = cs
    }

    fun rowToHz(row: Int): Double = rowStart[row] * binHz

    fun hzToRow(hz: Double): Int {
        val bin = (hz / binHz).roundToInt().coerceIn(0, bins - 1)
        // 最后一个 rowStart[r] <= bin 的行
        var lo = 0; var hi = rows - 1
        while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (rowStart[m] <= bin) lo = m else hi = m - 1 }
        return lo
    }

    /** 开始（或继续）后台计算所有未完成的列。 */
    fun start() = launchWorker()

    /** 停止后台计算；已开始的列不会再写入。 */
    fun cancel() {
        synchronized(lock) { generation++; job?.cancel() }
    }

    /** [startFrame, endFrame) 的数据变了（增益修改）：作废覆盖的列并重新计算。 */
    fun invalidate(startFrame: Long, endFrame: Long) {
        synchronized(lock) {
            generation++
            val c0 = (maxOf(0L, startFrame) / hop).toInt().coerceAtMost(baseColumns)
            val c1 = ((minOf(endFrame, frameCount) + hop - 1) / hop).toInt().coerceAtMost(baseColumns)
            for (c in c0 until c1) if (done[c]) { done[c] = false; doneCount-- }
            pyramidValid = false
            _progress.value = doneCount.toFloat() / baseColumns
        }
        launchWorker()
    }

    /** 等待当前后台任务结束（包括期间被替换的新任务）。 */
    suspend fun join() {
        while (true) {
            val j = synchronized(lock) { job } ?: return
            j.join()
            if (synchronized(lock) { job } === j) return
        }
    }

    private fun launchWorker() {
        synchronized(lock) {
            job?.cancel()
            val myGen = ++generation
            job = scope.launch(Dispatchers.Default) { computeAll(myGen) }
        }
    }

    private suspend fun computeAll(myGen: Int) {
        val todo = synchronized(lock) { (0 until baseColumns).filter { !done[it] } }
        val next = AtomicInteger(0)
        val workers = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
        coroutineScope {
            repeat(workers) {
                launch {
                    val w = FrameWorker()
                    val col = ByteArray(rows)
                    while (true) {
                        val i = next.getAndAdd(CHUNK_COLUMNS)
                        if (i >= todo.size) break
                        for (k in i until minOf(i + CHUNK_COLUMNS, todo.size)) {
                            ensureActive()
                            val c = todo[k]
                            w.baseColumn(c, col)
                            synchronized(lock) {
                                if (generation != myGen) throw CancellationException("过期")
                                col.copyInto(levels[0], c * rows)
                                if (!done[c]) { done[c] = true; doneCount++ }
                            }
                        }
                        _progress.value = synchronized(lock) { doneCount.toFloat() / baseColumns }
                    }
                }
            }
        }
        buildPyramid(myGen)
    }

    private suspend fun buildPyramid(myGen: Int) {
        for (l in 1 until levels.size) {
            coroutineContext.ensureActive()
            val prev = levels[l - 1]; val prevCols = levelColumns[l - 1]
            val cur = levels[l]
            for (c in 0 until levelColumns[l]) {
                val off = c * rows
                val first = c * PYRAMID_FACTOR
                for (r in 0 until rows) cur[off + r] = prev[first * rows + r]
                for (p in first + 1 until minOf(first + PYRAMID_FACTOR, prevCols)) {
                    val po = p * rows
                    for (r in 0 until rows) {
                        val v = prev[po + r].toInt() and 0xFF
                        if (v > (cur[off + r].toInt() and 0xFF)) cur[off + r] = v.toByte()
                    }
                }
            }
        }
        synchronized(lock) {
            if (generation == myGen) { pyramidValid = true; _progress.value = 1f }
        }
    }

    /** 渲染 [startFrame, endFrame) 为 [columns] 列。[reuse] 够大时复用它，减少大数组分配。 */
    suspend fun render(startFrame: Long, endFrame: Long, columns: Int, reuse: FloatArray? = null): SpecImage = withContext(Dispatchers.Default) {
        val out = reuse?.takeIf { it.size >= columns * rows } ?: FloatArray(columns * rows)
        val span = (endFrame - startFrame).toDouble() / columns
        if (span >= hop) renderCached(startFrame, columns, span, out) else renderDirect(startFrame, columns, span, out)
        SpecImage(columns, rows, out)
    }

    private fun colRange(start: Long, c: Int, span: Double): Pair<Long, Long> {
        val cs = start + (c * span).toLong()
        return cs to maxOf(cs + 1, start + ((c + 1) * span).toLong())
    }

    private suspend fun renderCached(start: Long, columns: Int, span: Double, out: FloatArray) {
        var level = 0
        if (synchronized(lock) { pyramidValid }) {
            var block = hop * PYRAMID_FACTOR
            while (level + 1 < levels.size && block <= span) { level++; block *= PYRAMID_FACTOR }
        }
        var block = hop
        repeat(level) { block *= PYRAMID_FACTOR }
        val data = levels[level]; val cols = levelColumns[level]
        val acc = IntArray(rows)
        for (c in 0 until columns) {
            coroutineContext.ensureActive()
            val (cs, ce) = colRange(start, c, span)
            val off = c * rows
            if (cs >= frameCount || ce <= 0) { out.fill(Float.NaN, off, off + rows); continue }
            val b0 = (maxOf(0L, cs) / block).toInt()
            val b1 = minOf(cols.toLong(), (ce + block - 1) / block).toInt()
            acc.fill(0)
            for (b in b0 until b1) {
                val bo = b * rows
                for (r in 0 until rows) { val v = data[bo + r].toInt() and 0xFF; if (v > acc[r]) acc[r] = v }
            }
            for (r in 0 until rows) out[off + r] = DEQUANT[acc[r]]
        }
    }

    private suspend fun renderDirect(start: Long, columns: Int, span: Double, out: FloatArray) {
        val w = FrameWorker()
        val rowPow = FloatArray(rows)
        for (c in 0 until columns) {
            coroutineContext.ensureActive()
            val (cs, ce) = colRange(start, c, span)
            val off = c * rows
            if (cs >= frameCount || ce <= 0) { out.fill(Float.NaN, off, off + rows); continue }
            rowPow.fill(0f)
            if (ce - cs <= subHop) {
                w.frameMax((cs + ce) / 2, rowPow)
            } else {
                var p = cs
                while (p < ce && p < frameCount) { w.frameMax(p, rowPow); p += subHop }
            }
            for (r in 0 until rows) out[off + r] = powerToDb(rowPow[r].toDouble())
        }
    }

    /** 每个线程一个：自带 FFT 与缓冲。 */
    private inner class FrameWorker {
        private val fft = RealFft(n)
        private val frame = FloatArray(n)
        private val pow = FloatArray(bins)
        private val subs = (hop / subHop).toInt()
        private val span = FloatArray((subs - 1) * subHop + n)
        private val rowPow = FloatArray(rows)

        /** 基础列 c：段内所有子帧（以子帧位置为中心）逐行取最大值，量化写入 out。 */
        fun baseColumn(c: Int, out: ByteArray) {
            val first = c * hop
            readPadded(first - n / 2, span.size, span)
            rowPow.fill(0f)
            for (t in 0 until subs) {
                if (first + t.toLong() * subHop >= frameCount) break
                span.copyInto(frame, 0, t * subHop, t * subHop + n)
                accumulate(rowPow)
            }
            for (r in 0 until rows) out[r] = quantize(rowPow[r])
        }

        /** 以 center 为中心的一帧，逐行取最大值累加到 acc。 */
        fun frameMax(center: Long, acc: FloatArray) {
            readPadded(center - n / 2, n, frame)
            accumulate(acc)
        }

        private fun accumulate(acc: FloatArray) {
            for (i in 0 until n) frame[i] *= win[i]
            fft.magnitudeSquared(frame, pow)
            for (r in 0 until rows) {
                var m = acc[r]
                for (k in rowStart[r] until rowStart[r + 1]) { val v = pow[k] * scale[k]; if (v > m) m = v }
                acc[r] = m
            }
        }

        /** 读 [pos, pos+len)，文件范围外补零。 */
        private fun readPadded(pos: Long, len: Int, dst: FloatArray) {
            dst.fill(0f, 0, len)
            val from = maxOf(0L, pos)
            val to = minOf(frameCount, pos + len)
            if (from >= to) return
            val tmp = if (from == pos) dst else FloatArray((to - from).toInt())
            val got = src.read(from, (to - from).toInt(), tmp)
            if (tmp !== dst) tmp.copyInto(dst, (from - pos).toInt(), 0, got)
        }
    }
}
