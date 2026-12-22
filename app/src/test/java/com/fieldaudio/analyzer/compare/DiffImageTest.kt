package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffImageTest {
    private val maxHz = 24000.0
    private val edges = bandEdges(maxHz, 48000.0 / FP_GRID_N)
    private val rows = edges.size - 1

    @Test fun rowsAreLogSpaced() {
        val img = diffImageOf(rows, 10, edges, 0.0, 0.2, FloatArray(rows * 10), maxHz)
        assertEquals(DIFF_IMAGE_ROWS, img.rows)
        assertEquals(20.0, img.loHz, 0.0); assertEquals(maxHz, img.hiHz, 0.0)
        assertEquals(10, img.cols)
    }

    @Test fun shortPulseSurvivesCompression() {
        val cols = 3000
        val d = FloatArray(rows * cols); for (r in 0 until rows) d[1500 * rows + r] = 30f
        val img = diffImageOf(rows, cols, edges, 0.0, 60.0, d, maxHz)
        assertEquals(DIFF_IMAGE_MAX_COLS, img.cols)
        assertTrue((0 until img.cols).any { c -> img.db[c * img.rows + 64] == 30f })
    }

    @Test fun nanIgnored() {
        val cols = 2048
        val d = FloatArray(rows * cols) { Float.NaN }
        for (r in 0 until rows) d[0 * rows + r] = -12f
        val img = diffImageOf(rows, cols, edges, 0.0, 40.0, d, maxHz)
        assertEquals(-12f, img.db[0 * img.rows + 10], 0f)
        assertTrue(img.db[5 * img.rows + 10].isNaN())
    }
}
