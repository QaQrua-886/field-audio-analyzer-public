package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveStatsTest {
    private val rate = 48000
    private val clean = sum(noise(1, -70.0), sweep(rate, 1.0, 6.0))
    private val frames = 8L * rate
    /** 有效信号分区取自干净的参照（对比时 NG 用参照的分区）。 */
    private val part = partition(envelopeDb(FnSource(frames, clean), 0, frames, rate))

    private fun stats(f: (Long) -> Float) = waveStats(FnSource(frames, f), rate, 0, frames, part.active, part.floorDb)

    @Test fun detectsClipping() {
        assertEquals(100L, stats { p -> if (p in 1000L until 1100L) 1f else noise(1, -60.0)(p) }.clipCount)
    }

    @Test fun detectsDropout() {
        val nz = noise(1, -70.0)
        val s = stats { p -> val t = p.toDouble() / rate; if (t >= 3.0 && t < 3.1) nz(p) else clean(p) }
        assertEquals(1, s.dropouts.size)
        assertEquals(3.0, s.dropouts[0].startSec, 0.01)
        assertEquals(3.1, s.dropouts[0].endSec, 0.01)
    }

    @Test fun detectsImpulse() {
        val s = stats(sum(noise(1, -60.0), gate(rate, 2.0, 0.001, tone(rate, 3000.0, -6.0))))
        assertEquals(1, s.impulses.size)
        assertEquals(2.0, s.impulses[0], 0.002)
    }

    @Test fun sweepHasNoImpulses() {
        val s = stats(clean)
        assertTrue(s.impulses.toString(), s.impulses.isEmpty())
        assertTrue(s.dropouts.isEmpty())
        assertEquals(0L, s.clipCount)
    }
}
