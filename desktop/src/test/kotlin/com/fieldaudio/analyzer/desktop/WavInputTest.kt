package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.audio.UnsupportedAudioException
import com.fieldaudio.analyzer.compare.Sensitivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

class WavInputTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun expectRejected(f: java.io.File) {
        try { openWav(f).close(); fail("should reject ${f.name}") }
        catch (e: UnsupportedAudioException) {
            assertTrue(e.message!!, e.message!!.contains("请先用 Audition 转成 WAV")); assertTrue(e.message!!.contains(f.name))
        }
    }

    @Test fun nonWavRejected() = expectRejected(tmp.newFile("x.mp3").also { it.writeBytes("ID3\u0004\u0000\u0000\u0000\u0000\u0000\u0000 not audio".toByteArray()) })

    @Test fun truncatedWavRejected() = expectRejected(tmp.newFile("short.wav").also { it.writeBytes(ByteArray(20) { 'R'.code.toByte() }) })

    @Test fun stereoUsesFirstChannel() {
        val f = tmp.newFile("st.wav")
        writeTestWav(f, 48000, 10.0, signal(3), { 0.0 })
        openWav(f).use { w ->
            assertEquals(2, w.channels); assertEquals(48000, w.rate)
            val buf = FloatArray(4800); w.src.read(48000L * 3, buf.size, buf)
            assertTrue("first channel has the sweep", buf.maxOf { abs(it) } > 0.3f)
            val base = openWav(wav(tmp.root, "b.wav", sig = signal(1)))
            base.use { b ->
                val rep = analyze(baselineRef(b), w, Sensitivity.MID)
                assertEquals("多声道文件，只分析第 1 声道", rep.notes.last())
            }
        }
    }
}
