package com.fieldaudio.analyzer.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMapTest {
    private val gray = ColorMaps.presets.first { it.name == "灰度" }

    @Test fun lutEndpointsMatchStops() {
        assertEquals(0xFF000000.toInt(), gray.lut[0])
        assertEquals(0xFFFFFFFF.toInt(), gray.lut[255])
        assertTrue((gray.lut[128] shr 16 and 0xFF) in 127..129)
    }

    @Test fun unsortedStopsAreSorted() {
        val a = ColorMap("a", listOf(ColorStop(0f, 0xFF000000.toInt()), ColorStop(0.5f, 0xFFFF0000.toInt()), ColorStop(1f, 0xFFFFFFFF.toInt())))
        val b = ColorMap("b", a.stops.reversed())
        assertArrayEquals(a.lut, b.lut)
    }

    @Test fun stopCountLimited() {
        assertSame(gray, gray.withoutStop(0))
        val eight = ColorMap("e", (0 until 8).map { ColorStop(it / 7f, 0xFF000000.toInt()) })
        assertSame(eight, eight.withStop(ColorStop(0.5f, 0xFFFFFFFF.toInt())))
        assertEquals(3, gray.withStop(ColorStop(0.5f, 0xFFFF0000.toInt())).stops.size)
    }

    @Test fun encodeDecodeRoundTrip() {
        ColorMaps.presets.forEach { m ->
            val d = decodeColorMap(encode(m))!!
            assertEquals(m.name, d.name)
            assertEquals(m.stops.size, d.stops.size)
            m.stops.zip(d.stops).forEach { (x, y) -> assertEquals(x.pos, y.pos, 1e-4f); assertEquals(x.argb, y.argb) }
        }
    }

    @Test fun decodeGarbageReturnsNull() {
        listOf("", "x|", "x|abc", "x|0.5:GG", "x|0.5:FF000000").forEach { assertNull(it, decodeColorMap(it)) }
    }

    @Test fun argbNaNIsTransparent() {
        assertEquals(0, gray.argb(Float.NaN, -120f, 0f))
        assertEquals(gray.lut[255], gray.argb(10f, -120f, 0f))
    }
}
