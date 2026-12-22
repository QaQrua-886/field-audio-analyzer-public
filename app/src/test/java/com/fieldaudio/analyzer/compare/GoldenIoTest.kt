package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/** 测试用金样：合成 [sec] 秒扫频的整段指纹。 */
fun synthGolden(id: String, addedAt: Long, sec: Double = 10.0, rate: Int = 48000, featureVersion: Int = FEATURE_VERSION): Golden {
    val f = sum(noise(1, -70.0), sweep(rate, 1.0, sec - 3))
    val n = (sec * rate).toLong()
    val src = FnSource(n, f)
    val fp = fingerprint(src, rate, 0, n)
    return Golden(id, "$id.wav", addedAt, rate, 0, FP_GRID_N, featureVersion, sec, 0.0, envelopeDb(src, 0, n, rate), fp)
}

class GoldenIoTest {
    @Test fun roundTrip() {
        val g = synthGolden("a", 123L)
        val bytes = ByteArrayOutputStream().also { writeGolden(g, it) }.toByteArray()
        val r = readGolden(ByteArrayInputStream(bytes))
        assertEquals(g.id, r.id); assertEquals(g.fileName, r.fileName); assertEquals(g.addedAt, r.addedAt)
        assertEquals(g.rate, r.rate); assertEquals(g.channel, r.channel); assertEquals(g.fftN, r.fftN)
        assertEquals(g.featureVersion, r.featureVersion); assertEquals(g.durationSec, r.durationSec, 0.0)
        assertEquals(g.delayToAnchorSec, r.delayToAnchorSec, 0.0)
        assertArrayEquals(g.env, r.env, 0f)
        val a = g.fp; val b = r.fp
        assertEquals(a.rate, b.rate); assertEquals(a.startSec, b.startSec, 0.0); assertEquals(a.endSec, b.endSec, 0.0)
        assertEquals(a.partition, b.partition)
        assertEquals(a.grid.rows, b.grid.rows); assertEquals(a.grid.cols, b.grid.cols)
        assertArrayEquals(a.grid.bandEdgesHz, b.grid.bandEdgesHz, 0.0)
        assertArrayEquals(a.grid.colTimesSec, b.grid.colTimesSec, 0.0)
        for (i in a.grid.db.indices) {
            val x = a.grid.db[i]; val y = b.grid.db[i]
            if (x.isNaN()) assertTrue(y.isNaN()) else assertEquals("cell $i", x, y, 0.006f)
        }
        assertTrue(a.activeSpec != null && a.noiseSpec != null)
        for ((p, q) in listOf(a.activeSpec!! to b.activeSpec!!, a.noiseSpec!! to b.noiseSpec!!)) {
            assertArrayEquals(p.db, q.db, 0f); assertEquals(p.binHz, q.binHz, 0.0)
            assertEquals(p.frames, q.frames); assertEquals(p.n, q.n); assertEquals(p.window, q.window)
        }
        assertEquals(a.wave, b.wave)
    }

    @Test(expected = IOException::class) fun badMagicThrows() {
        readGolden(ByteArrayInputStream(ByteArray(16) { it.toByte() }))
    }
}
