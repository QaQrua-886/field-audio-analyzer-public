package com.fieldaudio.analyzer.dsp

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class PeakReadoutTest {

    private val rate = 48000
    private val n = 8192
    private val binHz = rate.toDouble() / n

    private fun spectrumOf(freq: Double, amp: Double, w: WindowType): AvgSpectrum {
        val a = FloatArray(n * 3) { (amp * sin(2 * PI * freq * it / rate + 0.7)).toFloat() }
        val src = ChannelSource { s, c, out -> a.copyInto(out, 0, s.toInt(), s.toInt() + c); c }
        return averagedSpectrum(src, 0, a.size.toLong(), rate, n, w)
    }

    private fun tol(w: WindowType) = when (w) {
        WindowType.HANN, WindowType.BLACKMAN, WindowType.BLACKMAN_HARRIS -> 0.1
        else -> 0.3
    }

    private fun check(freq: Double, cursor: Double) {
        for (w in WindowType.values()) for (ampDb in listOf(0.0, -20.0)) {
            val r = peakReadout(spectrumOf(freq, Math.pow(10.0, ampDb / 20), w), cursor)
            assertEquals("$w $ampDb dB level", ampDb, r.db.toDouble(), tol(w))
            assertEquals("$w $ampDb dB freq", freq, r.freqHz, 0.5)
        }
    }

    @Test fun offBinToneAccuracy() = check(1000.0, 1003.0) // 1 kHz = bin 170.67

    @Test fun binHalfOffsetWorstCase() = check(170.5 * binHz, 170.5 * binHz + 8)

    @Test fun onBinTone() = check(200 * binHz, 200 * binHz - 10)

    @Test fun largeFftUsesCachedResponseAccurately() {
        val big = 65536
        val bin = rate.toDouble() / big
        val f = 1000.3 * bin / bin // 任意不在频点上的频率
        val a = FloatArray(big * 2) { (0.5 * sin(2 * PI * f * it / rate)).toFloat() }
        val src = ChannelSource { s, c, out -> a.copyInto(out, 0, s.toInt(), s.toInt() + c); c }
        for (w in listOf(WindowType.BLACKMAN_HARRIS, WindowType.HANN)) {
            val r = peakReadout(averagedSpectrum(src, 0, a.size.toLong(), rate, big, w), f + 2 * bin)
            assertEquals("$w", 20 * Math.log10(0.5), r.db.toDouble(), 0.1)
            assertEquals("$w", f, r.freqHz, 0.05)
        }
    }

    @Test fun equalTwinBinsStillCorrected() {
        // 两个相邻频点完全相等（单频在正中）时仍应识别为峰并修正到中点
        val db = FloatArray(n / 2 + 1) { -120f }
        db[99] = -40f; db[100] = -10f; db[101] = -10f; db[102] = -40f
        val r = peakReadout(AvgSpectrum(db, binHz, 1, n, WindowType.HANN), 103 * binHz)
        assertEquals(100.5 * binHz, r.freqHz, 0.05 * binHz)
        assertEquals(true, r.db > -10f)
    }

    @Test fun noiseRegionReturnsRawBin() {
        // 单调上升：±3 内最大值在边界且不是局部极大 → 原样返回光标所在频点
        val ramp = AvgSpectrum(FloatArray(n / 2 + 1) { -100f + it * 0.01f }, binHz, 1, n, WindowType.HANN)
        val r = peakReadout(ramp, 100 * binHz + 1)
        assertEquals(100 * binHz, r.freqHz, 1e-9)
        assertEquals(ramp.db[100], r.db)
        // 平坦：没有严格极大
        val flat = AvgSpectrum(FloatArray(n / 2 + 1) { -90f }, binHz, 1, n, WindowType.HANN)
        assertEquals(-90f, peakReadout(flat, 50 * binHz).db)
    }

    @Test fun cursorOutsideRangeIsClamped() {
        val s = spectrumOf(1000.0, 1.0, WindowType.HANN)
        peakReadout(s, -50.0)
        peakReadout(s, 0.0)
        // 光标夹到奈奎斯特频点；那里是量化噪声，可能吸附到 3 个频点内的噪声小峰
        val top = peakReadout(s, 99_999.0)
        assertEquals((s.db.size - 1).toDouble(), top.freqHz / binHz, 3.0)
    }
}
