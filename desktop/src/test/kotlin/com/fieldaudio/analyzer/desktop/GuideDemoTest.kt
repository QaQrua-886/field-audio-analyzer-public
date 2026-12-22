package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.library.*
import com.fieldaudio.analyzer.ui.guideDemo
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GuideDemoTest {
    @Test fun independentExamplesIdentifyBothChannels() {
        val examples = guideDemo()
        assertEquals(listOf("低频", "高频"), examples.map { it.band })
        for (x in examples) {
            assertTrue(x.report.alignment.reliable)
            assertEquals("底噪段", x.report.spectra.first().label)
            assertNotNull(x.report.diffImage)
            assertEquals(x.band, x.match.guesses.first().typeId)
            assertEquals(x.band, x.match.image?.guess?.typeId)
            assertTrue(diagnose(x.report, x.match).checks.any { it.band.startsWith(x.band + " ") })
        }
    }
}

/** 给 CPU 自检生成与缺陷库编码完全相同的合成差异图。 */
fun main(args: Array<String>) {
    val out = File(args.single()).apply { mkdirs() }
    for (example in guideDemo()) {
        val img = checkNotNull(example.report.diffImage)
        File(out, example.side + ".png").outputStream().use {
            writeGray16Png(img.cols, img.rows, diffImagePixels(img), it)
        }
    }
}
