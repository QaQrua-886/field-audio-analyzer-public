package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlignTest {
    private val rate = 48000
    private val base = sum(noise(1, -70.0), sweep(rate, 1.0, 6.0))

    private fun alignOf(refF: (Long) -> Float, ngF: (Long) -> Float, sec: Double = 10.0, refRate: Int = rate, ngRate: Int = rate): Alignment {
        val rf = (sec * refRate).toLong(); val nf = (sec * ngRate).toLong()
        val ref = FnSource(rf, refF); val ng = FnSource(nf, ngF)
        val p = partition(envelopeDb(ref, 0, rf, refRate))
        return align(ref, refRate, rf, p.active, ng, ngRate, nf)
    }

    @Test fun recoversFractionalDelay() {
        val a = alignOf(base, sum(noise(9, -70.0), delayed(rate, 0.1234, sweep(rate, 1.0, 6.0))))
        assertTrue(a.reliable)
        assertEquals(0.1234, a.delaySec, 0.001)
    }

    @Test fun negativeDelay() {
        val a = alignOf(base, sum(noise(9, -70.0), delayed(rate, -0.05, sweep(rate, 1.0, 6.0))))
        assertEquals(-0.05, a.delaySec, 0.001)
    }

    @Test fun clockDriftIsTrackedPerPiece() {
        // 10 个 0.5 s 噪声突发，间隔不规则（等间隔会让互相关在每个周期都有同样高的峰）；NG 时钟慢 50 ppm（设计文档的 10 分钟漂 30 ms）
        val starts = doubleArrayOf(0.2, 1.1, 2.3, 3.1, 4.4, 5.2, 6.6, 7.4, 8.7, 9.5)
        val bursts: (Long) -> Float = { p -> val t = p.toDouble() / rate; if (starts.any { t >= it && t < it + 0.5 }) noise(3, -10.0)(p) else 0f }
        val ref = sum(noise(1, -70.0), bursts)
        val ng: (Long) -> Float = { p -> bursts(Math.round(p / 1.00005)) + noise(9, -70.0)(p) }
        val a = alignOf(ref, ng, 11.0)
        assertTrue(a.pieces.size >= 8)
        val first = a.pieces.first(); val last = a.pieces.last()
        val expected = (last.refRange.startSec - first.refRange.startSec) * 0.00005
        assertEquals(expected, last.delaySec - first.delaySec, 0.0002)
        assertEquals(first.refRange.startSec + 0.25 + first.delaySec, a.toNg(first.refRange.startSec + 0.25), 1e-9)
    }

    @Test fun differentRates() {
        val ref = sum(noise(1, -70.0), sweep(44100, 1.0, 6.0))
        val ng = sum(noise(9, -70.0), delayed(48000, 0.08, sweep(48000, 1.0, 6.0)))
        val a = alignOf(ref, ng, refRate = 44100, ngRate = 48000)
        assertEquals(0.08, a.delaySec, 0.001)
    }

    @Test fun noiseOnlyHasLowConfidence() {
        val a = alignOf(noise(1, -40.0), noise(2, -40.0), 5.0)
        assertFalse(a.reliable)
        assertTrue(a.delaySec.isFinite())
    }

    /** 不规则的噪声猝发串：包络起音清楚，互相关只有一个峰。 */
    private fun bursts(totalSec: Double): (Long) -> Float {
        val starts = generateSequence(1.0) { it + 0.6 + (it * 7.31 % 1.0) * 0.9 }.takeWhile { it < totalSec - 1 }.toList()
        return sum(noise(1, -70.0), *starts.mapIndexed { i, t -> gate(rate, t, 0.15, noise(50L + i, -12.0)) }.toTypedArray())
    }

    @Test fun shortNgInsideLongRefAligns() {
        val ref = bursts(60.0)
        val n = (60.0 * rate).toLong(); val m = (10.0 * rate).toLong()
        val a = align(FnSource(n, ref), rate, n, listOf(TimeRange(1.0, 59.0)), FnSource(m, delayed(rate, 0.2, ref)), rate, m)
        assertTrue("reliable", a.reliable)
        assertEquals(0.2, a.delaySec, 0.002)
    }

    @Test fun delayOfSixSecondsAligns() {
        val ref = bursts(30.0)
        val n = (30.0 * rate).toLong()
        val a = align(FnSource(n, ref), rate, n, listOf(TimeRange(1.0, 29.0)), FnSource(n, delayed(rate, 6.0, ref)), rate, n)
        assertTrue("reliable", a.reliable)
        assertEquals(6.0, a.delaySec, 0.002)
    }

    private fun envAlignOf(refF: (Long) -> Float, ngF: (Long) -> Float, sec: Double = 10.0, refRate: Int = rate, ngRate: Int = rate): Alignment {
        val rf = (sec * refRate).toLong(); val nf = (sec * ngRate).toLong()
        val envR = envelopeDb(FnSource(rf, refF), 0, rf, refRate)
        val envN = envelopeDb(FnSource(nf, ngF), 0, nf, ngRate)
        return alignEnvelopes(envR, partition(envR).active, envN)
    }

    @Test fun envelopeOnlyRecoversFractionalDelay() {
        val a = envAlignOf(base, sum(noise(9, -70.0), delayed(rate, 0.1234, sweep(rate, 1.0, 6.0))))
        assertTrue(a.reliable)
        assertEquals(0.1234, a.delaySec, 0.002)
    }

    @Test fun envelopeOnlyTracksDrift() {
        val starts = doubleArrayOf(0.2, 1.1, 2.3, 3.1, 4.4, 5.2, 6.6, 7.4, 8.7, 9.5)
        val bursts: (Long) -> Float = { p -> val t = p.toDouble() / rate; if (starts.any { t >= it && t < it + 0.5 }) noise(3, -10.0)(p) else 0f }
        val ref = sum(noise(1, -70.0), bursts)
        val ng: (Long) -> Float = { p -> bursts(Math.round(p / 1.00005)) + noise(9, -70.0)(p) }
        val a = envAlignOf(ref, ng, 11.0)
        assertTrue(a.pieces.size >= 8)
        val first = a.pieces.first(); val last = a.pieces.last()
        val expected = (last.refRange.startSec - first.refRange.startSec) * 0.00005
        assertEquals(expected, last.delaySec - first.delaySec, 0.003)
    }

    @Test fun envelopeOnlyNoiseIsUnreliable() {
        assertFalse(envAlignOf(noise(1, -40.0), noise(2, -40.0), 5.0).reliable)
    }

    @Test fun envelopeOnlyDifferentRates() {
        val ref = sum(noise(1, -70.0), sweep(44100, 1.0, 6.0))
        val ng = sum(noise(9, -70.0), delayed(48000, 0.08, sweep(48000, 1.0, 6.0)))
        val a = envAlignOf(ref, ng, refRate = 44100, ngRate = 48000)
        assertTrue(a.reliable)
        assertEquals(0.08, a.delaySec, 0.002)
    }

    @Test fun loudClicksInNgDoNotBreakAlignment() {
        val clicks = listOf(2.5, 4.3, 8.12).mapIndexed { i, t -> gate(rate, t, 0.01, noise(40L + i, -6.0)) }
        val a = alignOf(base, sum(delayed(rate, 0.12, base), *clicks.toTypedArray()))
        assertTrue("reliable", a.reliable)
        assertEquals(0.12, a.delaySec, 0.002)
    }
}
