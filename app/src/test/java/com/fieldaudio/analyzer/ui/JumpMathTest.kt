package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.compare.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Test

class JumpMathTest {
    private fun assertRange(s: Double, e: Double, r: TimeRange) {
        assertEquals("start of $r", s, r.startSec, 1e-9); assertEquals("end of $r", e, r.endSec, 1e-9)
    }

    @Test fun padsQuarterOnEachSideAndMapsToNg() {
        val (a, b) = jumpWindow(TimeRange(0.8, 1.2), { it + 0.12 }, 10.0, 10.0)
        assertRange(0.7, 1.3, a)
        assertRange(0.82, 1.42, b)
    }

    @Test fun clampedInsideDurationNearEnd() {
        val (a, b) = jumpWindow(TimeRange(9.6, 10.0), { it + 0.12 }, 10.0, 10.0)
        assertRange(9.4, 10.0, a) // 9.5–10.1 平移到 9.4–10.0
        assertRange(9.4, 10.0, b) // 9.62–10.22 平移到 9.4–10.0
    }

    @Test fun clampedAtStart() {
        val (a, _) = jumpWindow(TimeRange(0.0, 0.4), { it }, 10.0, 10.0)
        assertRange(0.0, 0.6, a)
    }

    @Test fun shortEventExpandedToMinimumWindow() {
        val (a, b) = jumpWindow(TimeRange(5.0, 5.01), { it - 1.0 }, 10.0, 10.0)
        assertEquals(0.2, a.endSec - a.startSec, 1e-9)
        assertEquals(5.005, (a.startSec + a.endSec) / 2, 1e-9)
        assertEquals(0.2, b.endSec - b.startSec, 1e-9)
        assertEquals(4.005, (b.startSec + b.endSec) / 2, 1e-9)
    }

    @Test fun fileShorterThanWindowShowsWholeFile() {
        val (_, b) = jumpWindow(TimeRange(1.0, 3.0), { it }, 10.0, 0.5)
        assertRange(0.0, 0.5, b)
    }
}
