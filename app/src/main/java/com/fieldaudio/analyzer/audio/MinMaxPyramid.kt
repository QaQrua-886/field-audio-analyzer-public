package com.fieldaudio.analyzer.audio

import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

private const val READ_CHUNK = 65536

/**
 * 波形显示用的 min/max 金字塔：底层每 [blockSize] 帧一对 min/max，向上每级合并 2 块。
 * 缩小显示时每列取覆盖块的极值，单个尖峰也不会漏掉；每列跨度 < blockSize 帧时直接读原样本。
 * build/rebuild 在后台线程运行；query 可在任意线程调用（读到的可能是重建中的旧值，不会崩溃）。
 */
class MinMaxPyramid(private val src: ChannelSource, val frameCount: Long, val blockSize: Int = 256) {

    private val levelsMin: List<FloatArray>
    private val levelsMax: List<FloatArray>

    @Volatile var ready = false
        private set

    init {
        require(blockSize >= 1 && blockSize and (blockSize - 1) == 0) { "blockSize 必须是 2 的幂" }
        val mins = ArrayList<FloatArray>()
        val maxs = ArrayList<FloatArray>()
        var size = ceilDiv(frameCount, blockSize.toLong())
        require(size <= Int.MAX_VALUE) { "文件太长" }
        while (true) {
            mins += FloatArray(size.toInt()); maxs += FloatArray(size.toInt())
            if (size <= 1) break
            size = (size + 1) / 2
        }
        levelsMin = mins; levelsMax = maxs
    }

    /** 读完整个声道建立金字塔。可被取消。 */
    suspend fun build() {
        ready = false
        computeBase(0, frameCount)
        mergeUp(0, levelsMin[0].size)
        ready = true
    }

    /** 增益改变后只重算 [startFrame, endFrame) 覆盖的块及其上层。 */
    suspend fun rebuild(startFrame: Long, endFrame: Long) {
        val s = maxOf(0L, startFrame); val e = minOf(endFrame, frameCount)
        if (s >= e) return
        val b0 = (s / blockSize).toInt()
        val b1 = ceilDiv(e, blockSize.toLong()).toInt()
        computeBase(b0.toLong() * blockSize, minOf(b1.toLong() * blockSize, frameCount))
        mergeUp(b0, b1)
    }

    /**
     * [startFrame, endFrame) 均分为 [columns] 列，每列的 min/max 写入 outMin/outMax。
     * 超出文件范围的列为 0。
     */
    fun query(startFrame: Long, endFrame: Long, columns: Int, outMin: FloatArray, outMax: FloatArray) {
        if (columns <= 0 || endFrame <= startFrame) return
        val span = (endFrame - startFrame).toDouble() / columns
        if (span < blockSize) queryRaw(startFrame, endFrame, columns, span, outMin, outMax)
        else queryLevels(startFrame, columns, span, outMin, outMax)
    }

    private fun colRange(start: Long, c: Int, span: Double): Pair<Long, Long> {
        val cs = start + (c * span).toLong()
        val ce = maxOf(cs + 1, start + ((c + 1) * span).toLong())
        return cs to ce
    }

    private fun queryRaw(start: Long, end: Long, columns: Int, span: Double, outMin: FloatArray, outMax: FloatArray) {
        val readEnd = minOf(end, frameCount)
        val len = maxOf(0L, readEnd - maxOf(0L, start)).toInt()
        val buf = FloatArray(maxOf(len, 1))
        val got = if (len > 0) src.read(maxOf(0L, start), len, buf) else 0
        for (c in 0 until columns) {
            val (cs, ce) = colRange(start, c, span)
            var mn = Float.POSITIVE_INFINITY; var mx = Float.NEGATIVE_INFINITY
            for (p in maxOf(cs, 0L) until minOf(ce, start + got)) {
                val v = buf[(p - maxOf(0L, start)).toInt()]
                if (v < mn) mn = v
                if (v > mx) mx = v
            }
            if (mn > mx) { mn = 0f; mx = 0f }
            outMin[c] = mn; outMax[c] = mx
        }
    }

    private fun queryLevels(start: Long, columns: Int, span: Double, outMin: FloatArray, outMax: FloatArray) {
        // 选块长 ≤ 列跨度的最高一级
        var level = 0
        while (level + 1 < levelsMin.size && blockSize.toLong() shl (level + 1) <= span) level++
        val bl = blockSize.toLong() shl level
        val mins = levelsMin[level]; val maxs = levelsMax[level]
        for (c in 0 until columns) {
            val (cs, ce) = colRange(start, c, span)
            val b0 = maxOf(0L, cs / bl)
            val b1 = minOf(mins.size.toLong(), ceilDiv(ce, bl))
            var mn = Float.POSITIVE_INFINITY; var mx = Float.NEGATIVE_INFINITY
            for (b in b0 until b1) {
                val i = b.toInt()
                if (mins[i] < mn) mn = mins[i]
                if (maxs[i] > mx) mx = maxs[i]
            }
            if (mn > mx || cs >= frameCount) { mn = 0f; mx = 0f }
            outMin[c] = mn; outMax[c] = mx
        }
    }

    private suspend fun computeBase(from: Long, to: Long) {
        val mins = levelsMin[0]; val maxs = levelsMax[0]
        val buf = FloatArray(READ_CHUNK) // READ_CHUNK 是 blockSize 的整数倍
        var pos = from
        while (pos < to) {
            coroutineContext.ensureActive()
            val got = src.read(pos, minOf(READ_CHUNK.toLong(), to - pos).toInt(), buf)
            if (got <= 0) break
            var i = 0
            while (i < got) {
                val b = ((pos + i) / blockSize).toInt()
                val blockEnd = minOf(got, i + blockSize - ((pos + i) % blockSize).toInt())
                var mn = buf[i]; var mx = buf[i]
                for (j in i + 1 until blockEnd) { val v = buf[j]; if (v < mn) mn = v; if (v > mx) mx = v }
                mins[b] = mn; maxs[b] = mx
                i = blockEnd
            }
            pos += got
        }
    }

    private suspend fun mergeUp(b0: Int, b1: Int) {
        var lo = b0; var hi = b1
        for (l in 1 until levelsMin.size) {
            coroutineContext.ensureActive()
            lo /= 2; hi = (hi + 1) / 2
            val pm = levelsMin[l - 1]; val px = levelsMax[l - 1]
            val cm = levelsMin[l]; val cx = levelsMax[l]
            for (i in lo until minOf(hi, cm.size)) {
                val a = 2 * i; val b = minOf(2 * i + 1, pm.size - 1)
                cm[i] = minOf(pm[a], pm[b]); cx[i] = maxOf(px[a], px[b])
            }
        }
    }
}

private fun ceilDiv(a: Long, b: Long) = (a + b - 1) / b
