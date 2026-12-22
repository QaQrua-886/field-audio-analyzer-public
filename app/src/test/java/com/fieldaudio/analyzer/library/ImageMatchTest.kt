package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.DiffImage
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class ImageMatchTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun image(row: Int, value: Float = 28f, width: Int = 100) =
        DiffImage(128, width, 20.0, 20000.0, 0.0, 2.0, FloatArray(width * 128) {
            if (it % 128 in row..row+3) value else 0f
        })

    @Test fun pngRoundTripAndBandPolarity() {
        val img = image(20)
        val f = tmp.newFile("sample.png")
        f.outputStream().use { writeGray16Png(img.cols, img.rows, diffImagePixels(img), it) }
        val metadata = JSONObject().put("rows", 128).put("cols", 100).put("loHz", 20).put("hiHz", 20000)
        val stored = readPattern(f, metadata)
        assertTrue(imageScore(stored, pattern(image(20, width = 300))) >= 99)
        assertTrue(imageScore(stored, pattern(image(90))) < 40)
        assertTrue(imageScore(stored, pattern(image(20, -28f))) < 40)
        val corrupt = f.readBytes()
        corrupt[45] = (corrupt[45].toInt() xor 1).toByte()
        f.writeBytes(corrupt)
        assertTrue(runCatching { readPattern(f, metadata) }.isFailure)
    }

    @Test fun independentImageVoteAndRejection() {
        fun sample(id: String, row: Int) = LibSample(id, setOf(id), FloatArray(39), 1, "", pattern(image(row)))
        val lib = listOf(sample("low", 20), sample("high", 100))
        assertEquals("high", matchImage(image(100), lib).guess!!.typeId)
        assertNull(matchImage(image(60), lib).guess)
        assertNull(matchImage(null, lib).guess)
        assertNull(matchImage(image(20), emptyList()).guess)
        assertNull(matchImage(image(20, 0f), lib).guess)
    }
}
