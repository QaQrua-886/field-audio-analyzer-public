package com.fieldaudio.analyzer.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceLabelTest {
    @Test fun knownMimes() {
        assertEquals("MP3 解码", sourceLabelFor("audio/mpeg", "a.mp3"))
        assertEquals("Opus 解码", sourceLabelFor("audio/opus", "a.opus"))
    }

    /** 有的机型 MediaExtractor 对 FLAC 报告 audio/raw：按扩展名标注。 */
    @Test fun rawMimeFallsBackToExtension() {
        assertEquals("FLAC 解码", sourceLabelFor("audio/raw", "rec.FLAC"))
        assertEquals("解码", sourceLabelFor("audio/raw", "noext"))
    }
}
