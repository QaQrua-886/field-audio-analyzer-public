package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RegisterTest {
    private val rate = 48000
    private val sec = 10.0
    private val signal = sweep(rate, 1.0, 6.0)

    private fun reg(anchor: Golden?, f: (Long) -> Float, r: Int = rate, id: String = "g"): RegisterResult {
        val n = (sec * r).toLong()
        return registerGolden(anchor, FnSource(n, f), r, n, 0, "$id.wav", id, 1L)
    }

    private fun anchor() = (reg(null, sum(noise(1, -70.0), signal), id = "a") as RegisterResult.Ok).golden

    @Test fun secondGoldenLandsOnAnchorTimeline() {
        val a = anchor()
        assertEquals(0.0, a.delayToAnchorSec, 0.0)
        val r = reg(a, sum(noise(9, -70.0), delayed(rate, 0.3, signal)), id = "b")
        assertTrue(r.toString(), r is RegisterResult.Ok)
        val b = (r as RegisterResult.Ok).golden
        assertEquals(0.3, b.delayToAnchorSec, 0.002)
        val ga = a.fp.grid; val gb = b.fp.grid
        assertEquals(ga.cols, gb.cols); assertEquals(ga.rows, gb.rows)
        val diffs = ArrayList<Float>()
        for (c in 0 until ga.cols) {
            val t = ga.colTimesSec[c]
            if (a.fp.partition.active.none { t >= it.startSec + 0.05 && t <= it.endSec - 0.05 }) continue
            for (rr in 0 until ga.rows) { val x = ga[c, rr]; val y = gb[c, rr]; if (!x.isNaN() && !y.isNaN()) diffs += abs(x - y) }
        }
        assertTrue(diffs.size > 100)
        assertTrue("median |Δ| = ${diffs.sorted()[diffs.size / 2]}", diffs.sorted()[diffs.size / 2] <= 3f)
        assertEquals(a.fp.partition, b.fp.partition)
    }

    @Test fun rejectsDifferentRate() {
        val r = reg(anchor(), sum(noise(9, -70.0), sweep(44100, 1.0, 6.0)), r = 44100)
        assertTrue(r is RegisterResult.Rejected && r.reason.contains("采样率"))
    }

    @Test fun rejectsUnalignable() {
        val r = reg(anchor(), noise(5, -30.0))
        assertTrue(r is RegisterResult.Rejected && r.reason.contains("无法与第一个金样对齐"))
    }

    /** 声道与锚点不同（Important #4）。 */
    @Test fun rejectsDifferentChannel() {
        val n = (sec * rate).toLong()
        val r = registerGolden(anchor(), FnSource(n, sum(noise(9, -70.0), signal)), rate, n, 1, "c.wav", "c", 1L)
        assertTrue(r.toString(), r is RegisterResult.Rejected && r.reason.contains("声道"))
    }
}
