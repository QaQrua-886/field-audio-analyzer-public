package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.WindowType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaselineDiffsTest {

    private fun flat(rate: Int, n: Int, db: Float) =
        AvgSpectrum(FloatArray(n / 2 + 1) { db }, rate.toDouble() / n, 1, n, WindowType.HANN)

    @Test fun diffIsFileMinusBaseline() {
        val sp = mapOf(FileId(1) to flat(48000, 1024, -80f), FileId(2) to flat(48000, 1024, -70f))
        val d = baselineDiffs(FileId(1), listOf(FileId(1), FileId(2)), sp)
        assertEquals(setOf(FileId(2)), d.keys)
        d.getValue(FileId(2)).diff.forEach { assertEquals(10f, it, 0.01f) }
    }

    @Test fun rateMismatchLimitsToCommonBand() {
        val sp = mapOf(FileId(1) to flat(32000, 1024, -80f), FileId(2) to flat(48000, 1024, -80f))
        val d = baselineDiffs(FileId(1), listOf(FileId(2)), sp).getValue(FileId(2))
        assertEquals(16000.0, d.maxFreqHz, 1e-9)
        assertTrue(d.rateMismatch)
    }

    @Test fun noBaselineSpectrumGivesEmpty() {
        val sp = mapOf(FileId(2) to flat(48000, 1024, -80f))
        assertTrue(baselineDiffs(FileId(1), listOf(FileId(2)), sp).isEmpty())
        assertTrue(baselineDiffs(null, listOf(FileId(2)), sp).isEmpty())
    }
}
