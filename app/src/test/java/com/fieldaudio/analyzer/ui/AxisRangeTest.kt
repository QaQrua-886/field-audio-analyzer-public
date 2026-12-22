package com.fieldaudio.analyzer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AxisRangeTest {
    private val lim = AxisLimits(0.0, 24000.0, minSpan = 4.0, logFloor = 10.0)

    @Test fun mappingRoundTripLinearAndLog() {
        val r = AxisRange(100.0, 10000.0)
        for (log in listOf(false, true)) {
            for (t in listOf(0.0, 0.25, 0.5, 1.0)) assertEquals(t, r.fraction(r.value(t, log), log), 1e-9)
        }
        assertEquals(1000.0, r.value(0.5, log = true), 1e-6) // 对数轴中点是几何平均
        assertEquals(5050.0, r.value(0.5, log = false), 1e-6)
    }

    @Test fun zoomKeepsAnchorValueFixed() {
        val r = AxisRange(0.0, 24000.0)
        val anchor = r.value(0.1, false)
        val z = r.zoom(4.0, 0.1, false, lim)
        assertEquals(6000.0, z.hi - z.lo, 1e-6)
        assertEquals(anchor, z.value(0.1, false), 1e-6)
    }

    @Test fun zoomInOnFiftyHzInLogMode() {
        var r = AxisRange(10.0, 24000.0)
        repeat(20) { r = r.zoom(1.5, r.fraction(50.0, true), true, lim) }
        assertTrue("range $r", r.lo < 50 && r.hi > 50 && r.hi / r.lo < 2.5)
    }

    @Test fun zoomOutAndPanClampToLimits() {
        val r = AxisRange(1000.0, 2000.0)
        assertEquals(AxisRange(0.0, 24000.0), r.zoom(0.001, 0.5, false, lim))
        val p = r.pan(-100.0, false, lim) // 向低频拖很远
        assertEquals(0.0, p.lo, 1e-9); assertEquals(1000.0, p.hi, 1e-9)
        val q = r.pan(100.0, false, lim)
        assertEquals(24000.0, q.hi, 1e-9); assertEquals(23000.0, q.lo, 1e-9)
    }

    @Test fun minSpanIsRespected() {
        val z = AxisRange(40.0, 60.0).zoom(1000.0, 0.5, false, lim)
        assertEquals(4.0, z.hi - z.lo, 1e-9)
        assertEquals(50.0, (z.hi + z.lo) / 2, 1e-9)
    }

    @Test fun switchingToLogLiftsLowEdgeToFloor() {
        val c = AxisRange(0.0, 500.0).clamp(true, lim)
        assertEquals(10.0, c.lo, 1e-9)
        assertEquals(500.0, c.hi, 1e-9)
    }
}
