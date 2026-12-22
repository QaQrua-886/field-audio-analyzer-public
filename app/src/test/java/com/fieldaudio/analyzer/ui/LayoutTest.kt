package com.fieldaudio.analyzer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutTest {
    private val rows = listOf(FileId(1), FileId(2))
    private val all = Modules(wave = true, spec = true, fft = true)
    private val timeOnly = Modules(wave = true, spec = true, fft = false)
    private val fftOnly = Modules(wave = false, spec = false, fft = true)

    @Test fun wideTimeAndFft() = assertEquals(LayoutPlan.SideBySide(rows, fft = true), layoutPlan(true, all, rows))
    @Test fun wideTimeOnly() = assertEquals(LayoutPlan.SideBySide(rows, fft = false), layoutPlan(true, timeOnly, rows))
    @Test fun narrowBoth() = assertEquals(LayoutPlan.Paged(rows), layoutPlan(false, all, rows))
    @Test fun narrowTimeOnly() = assertEquals(LayoutPlan.RowsOnly(rows), layoutPlan(false, timeOnly, rows))
    @Test fun fftOnly() {
        assertEquals(LayoutPlan.FftOnly, layoutPlan(true, fftOnly, rows))
        assertEquals(LayoutPlan.FftOnly, layoutPlan(false, fftOnly, rows))
    }
    @Test fun nothingShownNoFft() = assertEquals(LayoutPlan.Empty, layoutPlan(true, timeOnly, emptyList()))
    @Test fun nothingShownWithFftShowsFftOnly() = assertEquals(LayoutPlan.FftOnly, layoutPlan(false, all, emptyList()))

    @Test fun cannotUncheckLastModule() {
        assertEquals(fftOnly, fftOnly.toggle(Module.FFT))
        assertEquals(Modules(wave = false, spec = true, fft = true), all.toggle(Module.WAVE))
    }

    @Test fun fillsWindow() {
        assertTrue(fillsWindow(Modules(wave = false, spec = true, fft = false), listOf(FileId(1))))
        assertFalse(fillsWindow(Modules(wave = false, spec = true, fft = false), rows))
        assertTrue(fillsWindow(fftOnly, rows))
        assertFalse(fillsWindow(timeOnly, listOf(FileId(1))))
    }

    @Test fun focusPairMovesToTopKeepingOthers() {
        val r = listOf(1, 2, 3, 5).map { FileId(it) }
        assertEquals(listOf(5, 3, 1, 2).map { FileId(it) }, focusOrder(r, FileId(5) to FileId(3)))
    }

    @Test fun focusOrderWithoutPairIsUnchanged() {
        val r = listOf(1, 2, 3).map { FileId(it) }
        assertEquals(r, focusOrder(r, null))
        assertEquals(r, focusOrder(r, FileId(7) to FileId(8)))
    }
}
