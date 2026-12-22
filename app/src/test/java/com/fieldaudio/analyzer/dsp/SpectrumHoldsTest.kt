package com.fieldaudio.analyzer.dsp

import org.junit.Assert.*
import org.junit.Test

class SpectrumHoldsTest {
    @Test fun independentSnapshotsWithStableColorsAndNoSilentEviction() {
        val s = AvgSpectrum(floatArrayOf(-80f, -5f, -65f), 100.0, 2, 4, WindowType.HANN)
        var bank = SpectrumHolds()
        repeat(32) { bank = bank.add("录音 $it", s) }
        s.db[1] = -42f
        assertEquals(32, bank.entries.map { it.argb }.distinct().size)
        assertEquals(-5f, bank.entries.first().spectrum.db[1], 0f)
        assertSame(bank, bank.add("溢出", s))
        val first = bank.entries.first()
        bank = bank.toggle(first.id)
        assertEquals(31, bank.visible.size)
        bank = bank.remove(first.id).add("右声道", s)
        assertEquals(first.argb, bank.entries.last().argb)
        assertEquals(32, bank.visible.size)
        assertEquals(-42f, bank.entries.last().spectrum.db[1], 0f)
    }
}
