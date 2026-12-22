package com.fieldaudio.analyzer.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompareTest {

    /** 人造谱：dB 值 = f(频率)，便于检查插值。 */
    private fun spec(rate: Int, n: Int, f: (Double) -> Float): AvgSpectrum {
        val bin = rate.toDouble() / n
        return AvgSpectrum(FloatArray(n / 2 + 1) { f(it * bin) }, bin, 3, n, WindowType.HANN)
    }

    @Test fun diffAlignsByFrequencyAndCommonRange() {
        val a = spec(48000, 8192) { (-60 + it / 1000).toFloat() }
        val b = spec(16000, 4096) { (-80 + it / 500).toFloat() }
        val d = diffCurve(a, b)
        assertEquals(8000.0, d.maxFreqHz, 1e-9)
        assertTrue(d.rateMismatch)
        assertTrue(d.freqHz.last() <= 8000.0)
        assertEquals(d.freqHz.size, d.a.size); assertEquals(d.freqHz.size, d.b.size); assertEquals(d.freqHz.size, d.diff.size)
        // A 的 bin 171 ≈ 1001.95 Hz：b 线性插值到该频率
        val k = 171
        val f = d.freqHz[k]
        assertEquals((-60 + f / 1000), d.a[k].toDouble(), 1e-4)
        assertEquals((-80 + f / 500), d.b[k].toDouble(), 1e-3)
        assertEquals(d.a[k] - d.b[k], d.diff[k], 1e-5f)
    }

    @Test fun identicalSpectraDiffZero() {
        val a = spec(48000, 8192) { (-50 - it / 300).toFloat() }
        val d = diffCurve(a, a)
        assertFalse(d.rateMismatch)
        assertEquals(24000.0, d.maxFreqHz, 1e-9)
        assertEquals(4097, d.freqHz.size)
        assertTrue(d.diff.all { it == 0f })
    }
}
