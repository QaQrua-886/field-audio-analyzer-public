package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TfGridTest {
    private val rate = 48000
    private val n = 2048
    private val binHz = rate.toDouble() / n
    private val edges = bandEdges(rate / 2.0, binHz)

    private fun times(sec: Double) = DoubleArray(((sec - 0.1) / GRID_HOP_SEC).toInt()) { 0.05 + it * GRID_HOP_SEC }

    private fun grid(f: (Long) -> Float, sec: Double): TfGrid {
        val frames = (sec * rate).toLong()
        return tfGrid(FnSource(frames, f), rate, frames, times(sec), edges, n)
    }

    private fun boxes(ref: (Long) -> Float, ng: (Long) -> Float, sec: Double) =
        diffBoxes(rangeOf(grid(ref, sec), 3f), grid(ng, sec), edges, binHz, thresholdDb = 10f)

    @Test fun gridShowsTone() {
        val g = grid(tone(rate, 1000.0, -20.0), 1.0)
        val r = (0 until g.rows).first { edges[it] <= 1000.0 && edges[it + 1] > 1000.0 }
        val c = g.cols / 2
        assertTrue("1k ${g.db[c * g.rows + r]}", g.db[c * g.rows + r] in -26f..-14f)
        assertTrue("far ${g.db[c * g.rows + g.rows - 1]}", g.db[c * g.rows + g.rows - 1] < -80f)
    }

    @Test fun pulseBoxIsBroadShort() {
        val ref = noise(1, -70.0)
        val b = boxes(ref, sum(ref, gate(rate, 1.0, 0.01, noise(5, -6.0))), 2.0)
        assertEquals(1, b.size)
        assertEquals(Shape.BROAD_SHORT, b[0].shape)
        val t0 = 0.05 + b[0].col0 * GRID_HOP_SEC; val t1 = 0.05 + b[0].col1 * GRID_HOP_SEC
        assertTrue("$t0..$t1", t0 <= 1.01 && t1 >= 1.0)
    }

    @Test fun humBoxIsNarrowSustained() {
        val ref = sum(noise(1, -70.0), sweep(rate, 0.5, 2.0))
        val b = boxes(ref, sum(ref, tone(rate, 50.0, -40.0)), 3.0)
        assertTrue(b.isNotEmpty())
        b.forEach {
            assertEquals(Shape.NARROW_SUSTAINED, it.shape)
            assertTrue(edges[it.row0] <= 50.0 && edges[it.row1 + 1] >= 50.0)
        }
    }

    @Test fun gapBoxIsMissing() {
        val ref = sum(noise(1, -70.0), sweep(rate, 0.5, 2.0))
        val nz = noise(1, -70.0)
        val ng: (Long) -> Float = { p -> val t = p.toDouble() / rate; if (t >= 1.2 && t < 1.7) nz(p) else ref(p) }
        assertTrue(boxes(ref, ng, 3.0).any { it.shape == Shape.MISSING })
    }

    @Test fun identicalHasNoBoxes() {
        val ref = sum(noise(1, -70.0), sweep(rate, 0.5, 2.0))
        assertTrue(boxes(ref, ref, 3.0).isEmpty())
        assertTrue(blockSsim(grid(ref, 3.0), grid(ref, 3.0)) >= 0.99f)
    }
}
