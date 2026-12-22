package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.DiffImage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class Png16Test {
    @Test fun roundTripWithImageIO() {
        val px = shortArrayOf(0, 1, 65535.toShort(), 32768.toShort(), 1234, 40000.toShort())
        val bytes = ByteArrayOutputStream().also { writeGray16Png(3, 2, px, it) }.toByteArray()
        val img = ImageIO.read(ByteArrayInputStream(bytes))
        assertEquals(3, img.width); assertEquals(2, img.height)
        assertEquals(16, img.colorModel.getComponentSize(0))
        for (y in 0 until 2) for (x in 0 until 3)
            assertEquals("($x,$y)", px[y * 3 + x].toInt() and 0xFFFF, img.raster.getSample(x, y, 0))
    }

    @Test fun encodingAndOrientation() {
        val img = DiffImage(2, 1, 20.0, 20000.0, 0.0, 1.0, floatArrayOf(-60f, 60f)) // 行 0 = 低频
        assertArrayEquals(shortArrayOf(65535.toShort(), 0), diffImagePixels(img))
        val nan = DiffImage(1, 1, 20.0, 20000.0, 0.0, 1.0, floatArrayOf(Float.NaN))
        assertEquals(32768, diffImagePixels(nan)[0].toInt() and 0xFFFF)
    }
}
