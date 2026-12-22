package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.WindowType
import com.fieldaudio.analyzer.dsp.diffCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiffReadoutTest {
    private fun flat(rate: Int, db: Float) = AvgSpectrum(FloatArray(513) { db }, rate / 1024.0, 1, 1024, WindowType.HANN)

    @Test fun readoutOutsideCommonBandIsNull() {
        val d = diffCurve(flat(96000, -60f), flat(44100, -70f))
        assertNull(diffAt(d, 30000.0))
        assertEquals(10f, diffAt(d, 1000.0)!!, 0.01f)
    }
}
