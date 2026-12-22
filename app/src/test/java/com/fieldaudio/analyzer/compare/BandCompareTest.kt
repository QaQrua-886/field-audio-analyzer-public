package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.WindowType
import com.fieldaudio.analyzer.dsp.averagedSpectrum
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BandCompareTest {
    private val rate = 48000

    private fun spec(f: (Long) -> Float): AvgSpectrum {
        val frames = 5L * rate
        return averagedSpectrum(FnSource(frames, f), 0, frames, rate, 8192, WindowType.BLACKMAN_HARRIS)
    }

    @Test fun noiseRiseReported() {
        val ref = spec(noise(1, -70.0))
        val d = bandDiffs(bandRanges(ref, 24000.0, 3f), spec(noise(2, -60.0)), 4f)
        assertTrue(d.isNotEmpty())
        d.forEach { assertTrue("${it.deltaDb}", it.deltaDb in 6f..12f) }
    }

    @Test fun humPeaksFound() {
        val ref = spec(noise(1, -70.0))
        val ng = spec(sum(noise(2, -70.0), tone(rate, 50.0, -40.0), tone(rate, 100.0, -45.0), tone(rate, 150.0, -50.0)))
        val p = newPeaks(ref, ng, 24000.0)
        for (hz in listOf(50.0, 100.0, 150.0)) assertTrue("$hz in ${p.map { it.hz }}", p.any { abs(it.hz - hz) <= 2.0 })
    }

    @Test fun sameSpectrumNoDiffs() {
        val ref = spec(noise(1, -70.0))
        assertTrue(bandDiffs(bandRanges(ref, 24000.0, 3f), spec(noise(2, -70.0)), 4f).isEmpty())
        assertTrue(newPeaks(ref, spec(noise(2, -70.0)), 24000.0).isEmpty())
    }

    @Test fun bandsAreFineBelow250Hz() {
        assertTrue(compareBands(24000.0).count { it.first >= 40.0 && it.second <= 60.0 } >= 2)
    }
}
