package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffColorsTest {
    private val hi = 0xFFFF5C7A.toInt(); private val lo = 0xFF38D7F0.toInt(); private val bg = 0xFF080B12.toInt()

    /** 期望值按重构前 CompareCharts.diffBitmap 的算法（Compose Color.copy(alpha).toArgb()）逐像素算出。 */
    @Test fun matchesOldBitmapPixels() {
        // 2 列 × 3 行；db[c*rows+r]
        val m = DiffMap(3, 2, DoubleArray(4), 0.0, 1.0, floatArrayOf(0f, 10f, Float.NaN, -30f, 18f, -6f))
        fun a(alpha: Float, rgb: Int) = (((alpha * 255f + 0.5f).toInt()) shl 24) or (rgb and 0xFFFFFF)
        // v=10 → a=(10-6)/24=1/6；v=-30 → 1；v=18 → 0.5；v=-6 → 0；NaN → 0
        val expected = IntArray(6)
        fun put(c: Int, r: Int, v: Int) { expected[(3 - 1 - r) * 2 + c] = v }
        put(0, 0, bg); put(0, 1, a(0.25f + 0.75f * (4f / 24f), hi)); put(0, 2, bg)
        put(1, 0, a(1f, lo)); put(1, 1, a(0.25f + 0.75f * 0.5f, hi)); put(1, 2, bg)
        assertArrayEquals(expected, diffMapArgb(m, hi, lo, bg))
    }

    /** 最低频带从 0 Hz 起时也不能算出 NaN（否则框画不出来）。 */
    @Test fun rowOfHzFiniteFromZeroHz() {
        val e = doubleArrayOf(0.0, 100.0, 1000.0, 10000.0)
        for (hz in listOf(0.0, 0.5, 20.0, 50.0, 99.0)) {
            val r = diffRowOfHz(e, hz)
            assertTrue("hz=$hz → $r", r.isFinite() && r in 0.0..1.0)
        }
        assertTrue(diffRowOfHz(e, 20.0) < diffRowOfHz(e, 50.0))
        assertEquals(1.0, diffRowOfHz(e, 100.0), 1e-9)
        assertEquals(2.5, diffRowOfHz(e, Math.sqrt(1000.0 * 10000.0)), 1e-9)
    }
}
