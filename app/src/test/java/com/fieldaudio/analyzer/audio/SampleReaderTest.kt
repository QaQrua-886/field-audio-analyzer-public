package com.fieldaudio.analyzer.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SampleReaderTest {

    /** 把原始整数按格式的字节数编码；bigEndian 时逐样本反转字节。 */
    private fun enc(raw: Long, bytes: Int, bigEndian: Boolean): ByteArray {
        val le = ByteArray(bytes) { ((raw ushr (8 * it)) and 0xFF).toByte() }
        return if (bigEndian) le.reversedArray() else le
    }

    private fun reader(format: SampleFormat, channels: Int, bigEndian: Boolean, data: ByteArray) =
        SampleReader(ByteArraySource(data), AudioInfo(48000, channels, format, bigEndian, 0, data.size.toLong() / (channels * format.bytes)))

    private fun read(r: SampleReader, ch: Int = 0, start: Long = 0, n: Int = r.info.frameCount.toInt()): FloatArray {
        val out = FloatArray(n)
        val got = r.readChannel(ch, start, n, out)
        return out.copyOf(got)
    }

    @Test fun decodesEveryFormatBothEndians() {
        // 每种整数格式：[正满幅, 0, 负满幅] 的原始值，以及期望的解码值
        val cases = mapOf(
            SampleFormat.U8 to Triple(longArrayOf(255, 128, 0), 8, true),
            SampleFormat.S16 to Triple(longArrayOf(0x7FFF, 0, 0x8000), 16, false),
            SampleFormat.S24_PACKED to Triple(longArrayOf(0x7FFFFF, 0, 0x800000), 24, false),
            SampleFormat.S24_IN_32_LEFT to Triple(longArrayOf(0x7FFFFF00, 0, 0x80000000), 24, false),
            SampleFormat.S24_IN_32_RIGHT to Triple(longArrayOf(0x007FFFFF, 0, 0xFF800000), 24, false),
            SampleFormat.S32 to Triple(longArrayOf(0x7FFFFFFF, 0, 0x80000000), 32, false),
        )
        for ((fmt, c) in cases) for (be in listOf(false, true)) {
            val (raws, bits, _) = c
            val data = raws.map { enc(it, fmt.bytes, be) }.reduce { a, b -> a + b }
            val got = read(reader(fmt, 1, be, data))
            val max = (1.0 - Math.pow(2.0, -(bits - 1).toDouble())).toFloat()
            assertArrayEquals("$fmt be=$be", floatArrayOf(max, 0f, -1f), got, 1e-6f)
        }
        for (be in listOf(false, true)) {
            val vals = floatArrayOf(0.25f, 0f, -1f)
            val data = vals.map { enc(it.toRawBits().toLong() and 0xFFFFFFFFL, 4, be) }.reduce { a, b -> a + b }
            assertArrayEquals("F32 be=$be", vals, read(reader(SampleFormat.F32, 1, be, data)), 0f)
        }
    }

    @Test fun s24in32LeftVsRightJustified() {
        val left = byteArrayOf(0x00, 0x56, 0x34, 0x12, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val right = byteArrayOf(0x56, 0x34, 0x12, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val l = read(reader(SampleFormat.S24_IN_32_LEFT, 1, false, left))
        val r = read(reader(SampleFormat.S24_IN_32_RIGHT, 1, false, right))
        assertArrayEquals(floatArrayOf(0x123456 / 8388608f, -1 / 8388608f), l, 0f)
        assertArrayEquals(l, r, 0f)
    }

    @Test fun picksRequestedChannel() {
        // 3 声道 S16，帧 i 的声道 c 值 = 100*c + i
        val data = (0 until 4).flatMap { i -> (0 until 3).map { c -> enc((100L * c + i), 2, false) } }.reduce { a, b -> a + b }
        val got = read(reader(SampleFormat.S16, 3, false, data), ch = 2)
        assertArrayEquals(FloatArray(4) { (200 + it) / 32768f }, got, 0f)
    }

    @Test fun pcmHeaderSkipAndPartialTailFrame() {
        val i = PcmParams(48000, 2, SampleFormat.S16, false, headerSkip = 10).toAudioInfo(10 + 4 * 7 + 3)
        assertEquals(7L, i.frameCount)
        assertEquals(10L, i.dataOffset)
        assertEquals(SampleFormat.S16, i.format)
        assertEquals(0L, PcmParams(headerSkip = 100).toAudioInfo(50).frameCount)
    }

    @Test fun readPastEndReturnsShortCount() {
        val r = reader(SampleFormat.S16, 1, false, ByteArray(20)) // 10 帧
        val out = FloatArray(8)
        assertEquals(4, r.readChannel(0, 6, 8, out))
        assertEquals(0, r.readChannel(0, 10, 8, out))
        assertEquals(0, r.readChannel(0, 99, 8, out))
    }

    @Test fun largeReadSpansManyBufferChunks() {
        val n = 100_000 // 双声道 S16 = 400 KB，跨过多个 64 KB 读缓冲
        val data = ByteArray(n * 4)
        for (i in 0 until n) { val v = (i % 30000).toLong(); enc(v, 2, false).copyInto(data, i * 4 + 2) }
        val got = read(reader(SampleFormat.S16, 2, false, data), ch = 1, start = 5, n = n - 5)
        assertEquals(n - 5, got.size)
        for (k in got.indices) assertEquals(((k + 5) % 30000) / 32768f, got[k], 0f)
    }
}
