package com.fieldaudio.analyzer.dsp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpectrogramEngineTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private class FnSource(val len: Long, val f: (Long) -> Float) : ChannelSource {
        @Volatile var gain: (Long) -> Float = { 1f }
        override fun read(startFrame: Long, count: Int, out: FloatArray): Int {
            if (startFrame >= len || startFrame < 0) return 0
            val n = minOf(count.toLong(), len - startFrame).toInt()
            for (i in 0 until n) { val p = startFrame + i; out[i] = f(p) * gain(p) }
            return n
        }
    }

    private fun tone(freq: Double, amp: Double) = { p: Long -> (amp * sin(2 * PI * freq * p / 48000)).toFloat() }

    /** 某列在 hz 附近 ±2 行内的最大 dB。 */
    private fun SpecImage.levelAt(e: SpectrogramEngine, c: Int, hz: Double): Float {
        val r = e.hzToRow(hz)
        return (maxOf(0, r - 2)..minOf(rows - 1, r + 2)).maxOf { db[c * rows + it] }
    }

    @Test fun shortBurstSurvivesFullZoomOut() = runBlocking {
        val len = 48000L * 600
        val mid = len / 2
        val burst = tone(5000.0, 1.0)
        val e = SpectrogramEngine(FnSource(len) { if (it in mid until mid + 480) burst(it) else 0f }, len, 48000, SpecSettings(), scope)
        e.start(); e.join()
        assertEquals(1f, e.progress.value, 0f)
        val img = e.render(0, len, 800)
        assertEquals(800, img.columns)
        val best = (0 until 800).maxOf { img.levelAt(e, it, 5000.0) }
        assertTrue("burst level $best", best > -20f)
        // 其它列在 5 kHz 是静音
        val quiet = (0 until 800).count { img.levelAt(e, it, 5000.0) > -100f }
        assertTrue("quiet columns $quiet", quiet <= 2)
    }

    @Test fun steadyToneLevel() = runBlocking {
        val len = 48000L * 10
        val e = SpectrogramEngine(FnSource(len, tone(1000.0, 1.0)), len, 48000, SpecSettings(), scope)
        e.start(); e.join()
        for (cols in listOf(50, 2000)) { // 50 列走缓存，2000 列（每列 < hop）直接现算
            val img = e.render(0, len, cols)
            // 跳过两端：分析帧伸出文件边界的部分补零，电平本来就偏低
            val edge = if (cols > 100) 10 else 1
            for (c in edge until cols - edge) assertEquals("cols=$cols c=$c", 0.0, img.levelAt(e, c, 1000.0).toDouble(), 1.0)
        }
    }

    @Test fun invalidateRecomputesRange() = runBlocking {
        val len = 48000L * 20
        val src = FnSource(len, tone(1000.0, 0.01)) // -40 dBFS
        val e = SpectrogramEngine(src, len, 48000, SpecSettings(), scope)
        e.start(); e.join()
        val g = Math.pow(10.0, 20.0 / 20).toFloat()
        src.gain = { if (it >= len / 2) g else 1f }
        e.invalidate(len / 2, len)
        e.join()
        val img = e.render(0, len, 100)
        for (c in 2 until 48) assertEquals("first c=$c", -40.0, img.levelAt(e, c, 1000.0).toDouble(), 1.0)
        for (c in 52 until 98) assertEquals("second c=$c", -20.0, img.levelAt(e, c, 1000.0).toDouble(), 1.0)
    }

    @Test fun cancelledJobDoesNotPublish() = runBlocking {
        val len = 48000L * 600
        val src = FnSource(len, tone(1000.0, 0.5))
        val old = SpectrogramEngine(src, len, 48000, SpecSettings(n = 2048), scope)
        old.start()
        old.cancel()
        old.join()
        assertTrue(old.progress.value < 1f)
        val fresh = SpectrogramEngine(src, len, 48000, SpecSettings(n = 512, window = WindowType.HANN), scope)
        fresh.start(); fresh.join()
        val img = fresh.render(0, len, 300)
        assertEquals(257, img.rows)
        assertEquals(257, fresh.rows)
    }

    @Test fun staleColumnNotWrittenAfterInvalidate() = runBlocking {
        // 后台计算进行中改增益并作废：最终结果必须全部是新增益
        val len = 48000L * 120
        val src = FnSource(len, tone(1000.0, 0.01))
        val e = SpectrogramEngine(src, len, 48000, SpecSettings(), scope)
        e.start()
        val g = Math.pow(10.0, 20.0 / 20).toFloat()
        src.gain = { g }
        e.invalidate(0, len)
        e.join()
        val img = e.render(0, len, 60)
        for (c in 1 until 59) assertEquals("c=$c", -20.0, img.levelAt(e, c, 1000.0).toDouble(), 1.0)
    }

    @Test fun columnsBeyondEndAreNaN() = runBlocking {
        val len = 48000L
        val e = SpectrogramEngine(FnSource(len, tone(1000.0, 1.0)), len, 48000, SpecSettings(), scope)
        e.start(); e.join()
        val img = e.render(0, len * 2, 100)
        assertTrue(img.db[99 * img.rows].isNaN())
        assertTrue(!img.db[10 * img.rows].isNaN())
    }

    /** 大 FFT 时低频必须保留逐频点分辨率（关注 50 Hz 等低频特征），高频才合并。 */
    @Test fun lowFrequenciesKeepFullBinResolution() {
        val e = SpectrogramEngine(FnSource(48000, tone(50.0, 1.0)), 48000, 48000, SpecSettings(n = 8192), scope)
        assertEquals(1024, e.rows)
        val binHz = 48000.0 / 8192
        for (k in 0..100) assertEquals("bin $k", k * binHz, e.rowToHz(e.hzToRow(k * binHz)), 1e-9)
        // 每行起点单调递增，最后一行一直覆盖到奈奎斯特
        for (r in 1 until e.rows) assertTrue(e.rowToHz(r) > e.rowToHz(r - 1))
        assertEquals(e.rows - 1, e.hzToRow(24000.0))
    }

    @Test fun separatesFiftyAndSixtyHz() = runBlocking {
        val len = 48000L * 5
        val e = SpectrogramEngine(FnSource(len, tone(50.0, 1.0)), len, 48000, SpecSettings(n = 8192), scope)
        e.start(); e.join()
        val img = e.render(0, len, 40)
        val c = 20
        val at50 = img.db[c * img.rows + e.hzToRow(50.0)]
        val at62 = img.db[c * img.rows + e.hzToRow(62.0)]
        assertTrue("50 Hz $at50 vs 62 Hz $at62", at50 - at62 > 20)
    }
}
