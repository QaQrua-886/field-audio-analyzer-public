package com.fieldaudio.analyzer.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class ExportTest {

    @Test fun exportRangeUsesSelectionElseWhole() {
        assertEquals(0L to 1000L, exportRange(null, 1000))
        assertEquals(100L to 300L, exportRange(Selection(100, 300), 1000))
        assertEquals(100L to 300L, exportRange(Selection(300, 100), 1000)) // 反向拖出的选区
        assertEquals(900L to 1000L, exportRange(Selection(900, 5000), 1000)) // 夹到文件内
    }

    @Test fun saveName() {
        assertEquals("rec_片段_093005.wav", defaultSaveName("rec.wav", LocalTime.of(9, 30, 5)))
        assertEquals("dump_片段_235959.wav", defaultSaveName("dump.pcm", LocalTime.of(23, 59, 59)))
        assertEquals("a.b_片段_000000.wav", defaultSaveName("a.b.raw", LocalTime.MIDNIGHT))
        assertEquals("noext_片段_120000.wav", defaultSaveName("noext", LocalTime.NOON))
    }
}
