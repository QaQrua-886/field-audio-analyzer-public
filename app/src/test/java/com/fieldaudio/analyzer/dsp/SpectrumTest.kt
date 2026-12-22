package com.fieldaudio.analyzer.dsp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class SpectrumTest {

    private fun arraySource(a: FloatArray) = ChannelSource { start, count, out ->
        if (start >= a.size) 0 else {
            val n = minOf(count.toLong(), a.size - start).toInt()
            a.copyInto(out, 0, start.toInt(), start.toInt() + n); n
        }
    }

    private fun sine(len: Int, freq: Double, amp: Double, rate: Int = 48000, phase: Double = 0.3) =
        FloatArray(len) { (amp * sin(2 * PI * freq * it / rate + phase)).toFloat() }

    private val binHz = 48000.0 / 8192

    @Test fun onBinFullScaleSineIs0dB() {
        val sig = arraySource(sine(8192 * 4, 171 * binHz, 1.0))
        for (w in WindowType.values()) {
            val s = averagedSpectrum(sig, 0, 8192L * 4, 48000, 8192, w)
            assertEquals("$w", 0.0, s.db[171].toDouble(), 0.01)
            assertEquals(binHz, s.binHz, 1e-9)
            assertEquals(4097, s.db.size)
            assertEquals(w, s.window)
        }
    }

    @Test fun minus20dBOnBin() {
        val sig = arraySource(sine(8192 * 2, 171 * binHz, 0.1))
        for (w in WindowType.values())
            assertEquals("$w", -20.0, averagedSpectrum(sig, 0, 8192L * 2, 48000, 8192, w).db[171].toDouble(), 0.01)
    }

    @Test fun dcIsNotDoubled() {
        val dc = arraySource(FloatArray(8192) { 0.5f })
        val s = averagedSpectrum(dc, 0, 8192, 48000, 8192, WindowType.HANN)
        assertEquals(20 * Math.log10(0.5), s.db[0].toDouble(), 0.01)
    }

    @Test fun frameCountWithOverlap() {
        val sig = arraySource(FloatArray(8192 * 4))
        assertEquals(7, averagedSpectrum(sig, 0, 8192L * 4, 48000, 8192, WindowType.HANN).frames)
        assertEquals(4, averagedSpectrum(sig, 0, 8192L * 4, 48000, 8192, WindowType.HANN, overlap = 0.0).frames)
    }

    @Test fun selectionShorterThanNGivesOneFrame() {
        val sig = arraySource(sine(48000, 1000.0, 1.0))
        val s = averagedSpectrum(sig, 0, 1000, 48000, 8192, WindowType.HANN)
        assertEquals(1, s.frames)
        assertEquals(4097, s.db.size)
        assertTrue(s.db.all { it.isFinite() })
    }

    @Test fun silenceIsFloored() {
        val s = averagedSpectrum(arraySource(FloatArray(4096)), 0, 4096, 48000, 1024, WindowType.HANN)
        assertTrue(s.db.all { it == -200f })
    }

    @Test fun windowsArePeriodicAndPeakAtCenter() {
        for (w in WindowType.values()) {
            val win = makeWindow(w, 1024)
            assertEquals("$w center", 1.0f, win[512], 1e-6f)
            assertEquals("$w symmetric", win[1], win[1023], 1e-6f)
        }
        assertEquals(WindowType.BLACKMAN_HARRIS, WindowType.DEFAULT)
    }

    @Test fun fftMatchesNaiveDft() {
        val n = 512
        val rnd = Random(42)
        val x = FloatArray(n) { rnd.nextFloat() * 2 - 1 }
        val out = FloatArray(n / 2 + 1)
        RealFft(n).magnitudeSquared(x, out)
        val naive = DoubleArray(n / 2 + 1) { k ->
            var re = 0.0; var im = 0.0
            for (i in 0 until n) { val a = -2 * PI * k * i / n; re += x[i] * cos(a); im += x[i] * sin(a) }
            re * re + im * im
        }
        val maxP = naive.max()
        for (k in naive.indices) assertTrue("k=$k", abs(out[k] - naive[k]) / maxP < 1e-4)
    }

    @Test fun fftSizesSupported() {
        for (n in listOf(512, 1024, 65536)) {
            val x = FloatArray(n); x[0] = 1f
            val out = FloatArray(n / 2 + 1)
            RealFft(n).magnitudeSquared(x, out)
            assertArrayEquals(FloatArray(n / 2 + 1) { 1f }, out, 1e-5f) // 单位脉冲的频谱是平的
        }
    }
}
