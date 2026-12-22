package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentsTest {
    private val rate = 48000

    private fun part(sec: Double, f: (Long) -> Float): Partition {
        val frames = (sec * rate).toLong()
        return partition(envelopeDb(FnSource(frames, f), 0, frames, rate))
    }

    @Test fun sweepWithSilences() {
        val p = part(10.0, sum(noise(1, -70.0), sweep(rate, 1.0, 6.0)))
        assertEquals(1, p.active.size)
        assertEquals(1.0, p.active[0].startSec, 0.02)
        assertEquals(7.0, p.active[0].endSec, 0.02)
        assertTrue("floor ${p.floorDb}", p.floorDb in -73f..-67f)
    }

    @Test fun shortGapsAreMerged() {
        val t = tone(rate, 1000.0, -10.0)
        assertEquals(1, part(3.0, sum(gate(rate, 0.5, 1.0, t), gate(rate, 1.55, 1.0, t))).active.size)
        assertEquals(2, part(3.0, sum(gate(rate, 0.5, 1.0, t), gate(rate, 1.8, 1.0, t))).active.size)
    }

    @Test fun allNoiseHasNoActive() {
        val p = part(3.0, noise(2, -60.0))
        assertTrue(p.active.isEmpty())
        assertEquals(3.0, p.noise.sumOf { it.length }, 0.01)
    }

    @Test fun silenceIsFinite() {
        val p = part(1.0) { 0f }
        assertEquals(-160f, p.floorDb)
        assertTrue(p.active.isEmpty())
    }

    @Test fun floorFoundWhenSignalFillsMostOfTheFile() {
        // 2 % 底噪（−70 dB）+ 98 % 有效信号（−9 dB）：第 10 百分位会落在信号上
        val env = FloatArray(10000) { if (it < 100 || it >= 9900) -70f else -9f }
        val p = partition(env)
        org.junit.Assert.assertEquals(-70f, p.floorDb, 0.5f)
        org.junit.Assert.assertEquals(1, p.active.size)
    }

    @Test fun digitalSilenceIgnoredForFloor() {
        val env = FloatArray(1000) { when { it < 300 -> ENV_FLOOR_DB; it < 400 -> -70f; else -> -20f } }
        org.junit.Assert.assertEquals(-70f, partition(env).floorDb, 0.5f)
    }

    @Test fun shortBurstIsNeitherActiveNorNoise() {
        // 底噪 −70 dB 里一个 10 ms（2 帧）的 −10 dB 咔嗒：太短不算有效段，但也不能算进底噪段
        val env = FloatArray(1000) { if (it in 500..501) -10f else -70f }
        val p = partition(env)
        assertTrue(p.active.isEmpty())
        assertTrue(p.noise.toString(), p.noise.none { it.startSec <= 500 * ENV_HOP_SEC && it.endSec >= 502 * ENV_HOP_SEC })
    }
}
