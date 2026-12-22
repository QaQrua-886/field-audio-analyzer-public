package com.fieldaudio.analyzer.audio

import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class MinMaxPyramidTest {

    /** 不占内存的虚拟信号：f(frame) 生成样本，乘以 gain(frame)。 */
    private class FnSource(val len: Long, val f: (Long) -> Float) : ChannelSource {
        var gain: (Long) -> Float = { 1f }
        override fun read(startFrame: Long, count: Int, out: FloatArray): Int {
            if (startFrame >= len) return 0
            val n = minOf(count.toLong(), len - startFrame).toInt()
            for (i in 0 until n) { val p = startFrame + i; out[i] = f(p) * gain(p) }
            return n
        }
    }

    private val tenMin = 48000L * 600
    private val spikeAt = 12_345_677L

    @Test fun singleSpikeVisibleWhenZoomedOut() = runTest {
        val src = FnSource(tenMin) { if (it == spikeAt) 0.9f else if (it == spikeAt + 5) -0.7f else 0f }
        val p = MinMaxPyramid(src, tenMin)
        assertFalse(p.ready)
        p.build()
        assertTrue(p.ready)
        val mn = FloatArray(1000); val mx = FloatArray(1000)
        p.query(0, tenMin, 1000, mn, mx)
        assertEquals(0.9f, mx.max(), 0f)
        assertEquals(-0.7f, mn.min(), 0f)
        val col = (spikeAt * 1000 / tenMin).toInt()
        assertEquals(0.9f, mx[col], 0f)
        assertEquals(1, mx.count { it > 0f })
    }

    @Test fun zoomedInMatchesRawSamples() = runTest {
        val src = FnSource(100_000) { sin(it * 0.01).toFloat() }
        val p = MinMaxPyramid(src, 100_000)
        p.build()
        // 每列 1 帧：等于原样本
        val mn = FloatArray(500); val mx = FloatArray(500)
        p.query(1000, 1500, 500, mn, mx)
        for (i in 0 until 500) { val v = sin((1000 + i) * 0.01).toFloat(); assertEquals(v, mn[i], 0f); assertEquals(v, mx[i], 0f) }
        // 每列 100 帧（< 256，直接读原样本）：等于该段真实极值
        val mn2 = FloatArray(10); val mx2 = FloatArray(10)
        p.query(2000, 3000, 10, mn2, mx2)
        for (c in 0 until 10) {
            val seg = (0 until 100).map { sin((2000 + c * 100 + it) * 0.01).toFloat() }
            assertEquals(seg.min(), mn2[c], 0f); assertEquals(seg.max(), mx2[c], 0f)
        }
    }

    @Test fun queryBeyondEndGivesZero() = runTest {
        val p = MinMaxPyramid(FnSource(1000) { 0.5f }, 1000)
        p.build()
        val mn = FloatArray(4); val mx = FloatArray(4)
        p.query(0, 2000, 4, mn, mx)
        assertEquals(0.5f, mx[1], 0f)
        assertEquals(0f, mx[3], 0f); assertEquals(0f, mn[3], 0f)
    }

    @Test fun rebuildRangeAfterGain() = runTest {
        val src = FnSource(tenMin) { if (it == spikeAt) 0.9f else 0f }
        val p = MinMaxPyramid(src, tenMin)
        p.build()
        val g = 10.0.pow(6.0 / 20).toFloat()
        src.gain = { if (it in 12_000_000L until 13_000_000L) g else 1f }
        p.rebuild(12_000_000L, 13_000_000L)
        val mn = FloatArray(1000); val mx = FloatArray(1000)
        p.query(0, tenMin, 1000, mn, mx)
        assertEquals(1.796f, mx.max(), 0.001f)
    }

    private fun Double.pow(e: Double) = Math.pow(this, e)
}
