package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoldenGroupTest {
    private val base = synthGolden("a", 1L, 4.0)

    /** 同一份指纹，时频格换成 [f] 给出的值（列, 行 → dB）。 */
    private fun withGrid(id: String, addedAt: Long, f: (Int, Int) -> Float): Golden {
        val g = base.fp.grid
        val db = FloatArray(g.db.size) { f(it / g.rows, it % g.rows) }
        val fp = base.fp.let { Fingerprint(it.rate, it.startSec, it.endSec, it.partition, TfGrid(g.rows, g.cols, g.bandEdgesHz, g.colTimesSec, db), it.activeSpec, it.noiseSpec, it.wave) }
        return Golden(id, "$id.wav", addedAt, base.rate, 0, base.fftN, FEATURE_VERSION, base.durationSec, 0.0, base.env, fp)
    }

    @Test fun singleGoldenMatchesSingleReference() {
        val a = goldenReference(listOf(base)).grid(3f); val b = singleReference(base.fp).grid(3f)
        assertEquals(b.rows, a.rows); assertEquals(b.cols, a.cols)
        assertArrayEquals(b.lo, a.lo, 1e-4f); assertArrayEquals(b.hi, a.hi, 1e-4f)
        assertEquals(1, goldenReference(listOf(base)).members)
    }

    @Test fun twoGoldensUseMinMax() {
        val r = goldenReference(listOf(withGrid("a", 1, { _, _ -> -60f }), withGrid("b", 2, { _, _ -> -50f }))).grid(3f)
        assertEquals(-63f, r.lo[5], 1e-4f); assertEquals(-47f, r.hi[5], 1e-4f)
    }

    @Test fun manyGoldensUseMedianSpread() {
        val vals = floatArrayOf(-50f, -51f, -49f, -50f, -80f)
        val ref = goldenReference(vals.mapIndexed { i, v -> withGrid("g$i", i.toLong(), { _, _ -> v }) })
        val r = ref.grid(3f)
        val half = 3 * 1.4826f
        assertEquals(-50f - half, r.lo[7], 1e-3f); assertEquals(-50f + half, r.hi[7], 1e-3f)
        assertEquals(5, ref.members)
        assertEquals(-50f, ref.fp.grid.db[7], 1e-3f)
    }

    @Test fun uncoveredCellsAreNaN() {
        val g = base.fp.grid
        val cut = g.cols - (2.0 / GRID_HOP_SEC).toInt()
        // 锚点最后一列也没有值（例如超出文件）；第二个金样短 2 s，末尾 2 s 的列为 NaN
        val anchor = withGrid("a", 1, { c, _ -> if (c == g.cols - 1) Float.NaN else -60f })
        val short = withGrid("b", 2, { c, _ -> if (c >= cut) Float.NaN else -50f })
        val r = goldenReference(listOf(anchor, short)).grid(3f)
        val covered = (cut + 1) * g.rows + 4
        assertEquals(-63f, r.lo[covered], 1e-4f); assertEquals(-57f, r.hi[covered], 1e-4f)
        val none = (g.cols - 1) * g.rows + 4
        assertTrue(r.lo[none].isNaN() && r.hi[none].isNaN())
        assertEquals(-63f, r.lo[4], 1e-4f); assertEquals(-47f, r.hi[4], 1e-4f)
    }
}
