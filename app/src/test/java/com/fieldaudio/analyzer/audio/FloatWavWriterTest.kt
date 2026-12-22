package com.fieldaudio.analyzer.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FloatWavWriterTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun roundTripStereo() {
        val f = tmp.newFile("x.wav")
        val frames = 1000
        val data = FloatArray(frames * 2) { i -> ((i % 97) - 48) / 50f }
        val n = FloatWavWriter(f, 48000, 2).use { w ->
            w.write(data.copyOfRange(0, 600), 300)
            w.write(data.copyOfRange(600, 1400), 400)
            w.write(data.copyOfRange(1400, 2000), 300)
            w.finish()
        }
        assertEquals(1000L, n)
        val info = parseWav(ByteArraySource(f.readBytes()))
        assertEquals(SampleFormat.F32, info.format)
        assertEquals(2, info.channels); assertEquals(48000, info.sampleRate); assertEquals(1000L, info.frameCount)
        val r = SampleReader(ByteArraySource(f.readBytes()), info)
        for (ch in 0..1) {
            val out = FloatArray(frames)
            assertEquals(frames, r.readChannel(ch, 0, frames, out))
            for (i in 0 until frames) assertEquals(data[i * 2 + ch], out[i], 0f)
        }
    }

    @Test fun closeWithoutFinishDeletesFile() {
        val f = tmp.newFile("y.wav")
        FloatWavWriter(f, 44100, 1).use { it.write(FloatArray(10), 10) }
        assertFalse(f.exists())
    }
}
