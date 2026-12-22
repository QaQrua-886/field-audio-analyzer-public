package com.fieldaudio.analyzer.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class WavWriterTest {

    private fun write(format: SampleFormat, samples: FloatArray, rate: Int = 48000): ByteArray {
        val out = ByteArrayOutputStream()
        writeMonoWav(out, rate, format, samples.size.toLong()) { start, buf, n ->
            samples.copyInto(buf, 0, start.toInt(), start.toInt() + n)
        }
        return out.toByteArray()
    }

    private fun readBack(bytes: ByteArray): Pair<AudioInfo, FloatArray> {
        val src = ByteArraySource(bytes)
        val info = parseWav(src)
        val out = FloatArray(info.frameCount.toInt())
        SampleReader(src, info).readChannel(0, 0, out.size, out)
        return info to out
    }

    private fun lsb(f: SampleFormat) = when (f) {
        SampleFormat.U8 -> 1.0 / 128
        SampleFormat.S16 -> 1.0 / 32768
        SampleFormat.S24_PACKED -> 1.0 / 8388608
        SampleFormat.S32 -> 1.0 / 2147483648.0 + 1e-7 // Float 精度限制
        else -> 0.0
    }

    @Test fun roundTripAllOutputFormats() {
        // 10000 点跨过多个 4096 帧的写块
        val sine = FloatArray(10_000) { (0.8 * sin(2 * PI * 997 * it / 48000)).toFloat() }
        for (f in listOf(SampleFormat.U8, SampleFormat.S16, SampleFormat.S24_PACKED, SampleFormat.S32, SampleFormat.F32)) {
            val (info, back) = readBack(write(f, sine))
            assertEquals(f, info.format)
            assertEquals(1, info.channels)
            assertEquals(48000, info.sampleRate)
            assertEquals(sine.size.toLong(), info.frameCount)
            for (i in sine.indices) assertEquals("$f @$i", sine[i].toDouble(), back[i].toDouble(), lsb(f))
        }
    }

    @Test fun s24in32SourcesSaveAsPacked24() {
        assertEquals(SampleFormat.S24_PACKED, outputFormatFor(SampleFormat.S24_IN_32_LEFT))
        assertEquals(SampleFormat.S24_PACKED, outputFormatFor(SampleFormat.S24_IN_32_RIGHT))
        for (f in listOf(SampleFormat.U8, SampleFormat.S16, SampleFormat.S24_PACKED, SampleFormat.S32, SampleFormat.F32))
            assertEquals(f, outputFormatFor(f))

        val values = intArrayOf(0x123456, -1, 0x7FFFFF, -0x800000, 0, -0x2468AC)
        for (left in listOf(true, false)) {
            val fmt = if (left) SampleFormat.S24_IN_32_LEFT else SampleFormat.S24_IN_32_RIGHT
            val bb = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            values.forEach { bb.putInt(if (left) it shl 8 else it) }
            val src = SampleReader(ByteArraySource(bb.array()), AudioInfo(48000, 1, fmt, false, 0, values.size.toLong()))
            val decoded = FloatArray(values.size).also { src.readChannel(0, 0, values.size, it) }
            val (info, back) = readBack(write(outputFormatFor(fmt), decoded))
            assertEquals(SampleFormat.S24_PACKED, info.format)
            assertArrayEquals("left=$left", decoded, back, 0f)
            assertArrayEquals(FloatArray(values.size) { values[it] / 8388608f }, back, 0f)
        }
    }

    @Test fun intFormatsSaturate() {
        for (f in listOf(SampleFormat.U8, SampleFormat.S16, SampleFormat.S24_PACKED, SampleFormat.S32)) {
            val (_, back) = readBack(write(f, floatArrayOf(1.5f, -3f, 1f)))
            val max = (1 - lsb(f).let { if (f == SampleFormat.S32) 1.0 / 2147483648.0 else it }).toFloat()
            assertArrayEquals("$f", floatArrayOf(max, -1f, max), back, 1e-7f)
        }
        val (_, f32) = readBack(write(SampleFormat.F32, floatArrayOf(1.5f, -3f)))
        assertArrayEquals(floatArrayOf(1.5f, -3f), f32, 0f)
    }

    @Test fun headerSizesCorrect() {
        for (f in listOf(SampleFormat.U8, SampleFormat.S16, SampleFormat.S24_PACKED, SampleFormat.F32)) {
            val n = 7 // U8/S24 奇数长度时 data 后要补 1 字节
            val b = write(f, FloatArray(n))
            val le = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("$f RIFF", (b.size - 8), le.getInt(4))
            val dataSize = n * f.bytes
            assertEquals("$f data", dataSize, le.getInt(b.size - dataSize - (dataSize and 1) - 4))
            assertEquals("$f even", 0, b.size and 1)
        }
    }
}
