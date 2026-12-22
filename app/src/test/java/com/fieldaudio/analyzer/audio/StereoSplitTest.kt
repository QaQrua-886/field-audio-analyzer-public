package com.fieldaudio.analyzer.audio

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class StereoSplitTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun separatesBothChannelsWithoutRoundingOrChangingRate() {
        for (format in SampleFormat.values()) for (big in listOf(false, true)) {
            val info = AudioInfo(96000, 2, format, big, 7, 8193)
            val raw = ByteArray(7 + 8193 * info.blockAlign) { (it * 71).toByte() }
            val pair = splitStereo(ByteArraySource(raw), info, "a.b.wav", tmp.root)
            assertEquals(listOf("a.b_L.wav", "a.b_R.wav"), pair.map { it.name })
            pair.forEachIndexed { side, part ->
                val bytes = part.file.readBytes()
                val mono = parseWav(ByteArraySource(bytes))
                assertEquals(info.copy(channels = 1, format = outputFormatFor(format), bigEndian = false,
                    dataOffset = mono.dataOffset), mono)
                val n = mono.format.bytes
                for (frame in 0..8192) for (j in 0 until n) {
                    val byte = j + if (format == SampleFormat.S24_IN_32_LEFT) 1 else 0
                    val off = 7 + frame * info.blockAlign + side * format.bytes
                    assertEquals(raw[off + if (big) format.bytes - 1 - byte else byte],
                        bytes[mono.dataOffset.toInt() + frame * n + j])
                }
                assertTrue(part.file.delete())
            }
        }
    }

    @Test fun failureLeavesNoHalfPair() {
        val info = AudioInfo(48000, 2, SampleFormat.S16, false, 0, 100)
        assertThrows(IOException::class.java) { splitStereo(ByteArraySource(ByteArray(5)), info, "x", tmp.root) }
        assertEquals(0, tmp.root.listFiles()!!.size)
    }
}
