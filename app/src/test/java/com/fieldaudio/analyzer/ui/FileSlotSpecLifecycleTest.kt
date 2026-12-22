package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.audio.AudioInfo
import com.fieldaudio.analyzer.audio.ByteArraySource
import com.fieldaudio.analyzer.audio.SampleFormat
import com.fieldaudio.analyzer.audio.SampleReader
import com.fieldaudio.analyzer.dsp.SpecSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class FileSlotSpecLifecycleTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()

    /** 2 声道 16 bit、20 秒（48 kHz）的噪声，足够让时频图算一会儿。 */
    private fun slot(): FileSlot {
        val frames = 48000L * 20
        val rnd = java.util.Random(1)
        val bytes = ByteArray((frames * 4).toInt()).also { rnd.nextBytes(it) }
        val info = AudioInfo(48000, 2, SampleFormat.S16, false, 0, frames)
        return FileSlot("t", info, SampleReader(ByteArraySource(bytes), info), scope, SpecSettings(), onError = { throw it }) {}
    }

    @Test fun engineCreatedOnlyWhenActiveAndReleasedWhenHidden() = runBlocking {
        val s = slot()
        assertNull(s.spectrogram)
        s.setSpecActive(true)
        val first = s.spectrogram
        assertNotNull(first)
        delay(20) // 计算进行中
        s.setSpecActive(false)
        assertNull(s.spectrogram)
        withTimeout(5000) { first!!.join() } // 旧引擎能停下
        s.setSpecActive(true)
        val second = s.spectrogram!!
        assertNotSame(first, second)
        withTimeout(60000) { second.join() }
        org.junit.Assert.assertEquals(1f, second.progress.value, 1e-6f)
        s.close()
    }

    @Test fun channelSwitchWithoutEngineDoesNotThrow() {
        val s = slot()
        s.selectChannel(1)
        assertNull(s.spectrogram)
        s.setSpecActive(true)
        assertNotNull(s.spectrogram)
        s.close()
    }
}
