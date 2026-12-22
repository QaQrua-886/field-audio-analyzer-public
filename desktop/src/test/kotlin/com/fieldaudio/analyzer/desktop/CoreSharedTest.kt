package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.audio.FileChannelSource
import com.fieldaudio.analyzer.audio.SampleReader
import com.fieldaudio.analyzer.audio.parseWav
import com.fieldaudio.analyzer.compare.fingerprint
import com.fieldaudio.analyzer.library.LibraryStore
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.project.ProjectStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

class CoreSharedTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun coreRunsOnDesktopJvm() {
        val f = tmp.newFile("sine.wav")
        writeTestWav(f, 48000, 2.0, { t: Double -> 0.5 * Math.sin(2 * Math.PI * 1000 * t) })
        FileChannel.open(f.toPath(), StandardOpenOption.READ).use { ch ->
            val src = FileChannelSource(ch)
            val info = parseWav(src)
            assertEquals(48000, info.sampleRate)
            val reader = SampleReader(src, info)
            fingerprint({ s, n, out -> reader.readChannel(0, s, n, out) }, info.sampleRate, 0, info.frameCount)
        }
        val ps = ProjectStore(tmp.newFolder("projects")); val p = ps.create("p")
        assertEquals(OK_TYPE, LibraryStore(ps).types(p.id).first().id)
    }
}
