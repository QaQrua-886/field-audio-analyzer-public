package com.fieldaudio.analyzer.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayOutputStream

class WavParserTest {

    private fun src(b: ByteArray) = ByteArraySource(b)

    private fun ByteArrayOutputStream.le16(v: Int) { write(v and 0xFF); write((v ushr 8) and 0xFF) }
    private fun ByteArrayOutputStream.le32(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xFF).toInt()) }
    private fun ByteArrayOutputStream.tag(s: String) { write(s.toByteArray(Charsets.US_ASCII)) }

    /** 拼一个 WAV 文件。fmtTag 0xFFFE 时写 extensible 头，SubFormat 用 [subFormat]。 */
    private fun buildWav(
        fmtTag: Int, bits: Int, ch: Int, rate: Int, data: ByteArray,
        extraChunksBeforeFmt: ByteArray = ByteArray(0),
        dataSizeField: Long? = null,
        subFormat: Int = 1,
        riff: String = "RIFF",
    ): ByteArray {
        val blockAlign = ch * ((bits + 7) / 8)
        val fmt = ByteArrayOutputStream().apply {
            le16(fmtTag); le16(ch); le32(rate.toLong()); le32(rate.toLong() * blockAlign); le16(blockAlign); le16(bits)
            if (fmtTag == 0xFFFE) {
                le16(22); le16(bits); le32(0)
                le16(subFormat)
                write(byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x10, 0x00, 0x80.toByte(), 0x00, 0x00, 0xAA.toByte(), 0x00, 0x38, 0x9B.toByte(), 0x71))
            }
        }.toByteArray()
        val body = ByteArrayOutputStream().apply {
            tag("WAVE")
            write(extraChunksBeforeFmt)
            tag("fmt "); le32(fmt.size.toLong()); write(fmt)
            tag("data"); le32(dataSizeField ?: data.size.toLong()); write(data)
        }.toByteArray()
        return ByteArrayOutputStream().apply { tag(riff); le32(body.size.toLong()); write(body) }.toByteArray()
    }

    @Test fun pcm16Stereo() {
        val i = parseWav(src(buildWav(1, 16, 2, 48000, ByteArray(400))))
        assertEquals(48000, i.sampleRate)
        assertEquals(2, i.channels)
        assertEquals(SampleFormat.S16, i.format)
        assertFalse(i.bigEndian)
        assertEquals(44L, i.dataOffset)
        assertEquals(100L, i.frameCount)
    }

    @Test fun pcm24AndFloat32AndU8() {
        assertEquals(SampleFormat.S24_PACKED, parseWav(src(buildWav(1, 24, 1, 96000, ByteArray(30)))).format)
        val f = parseWav(src(buildWav(3, 32, 2, 44100, ByteArray(80))))
        assertEquals(SampleFormat.F32, f.format); assertEquals(10L, f.frameCount)
        assertEquals(SampleFormat.U8, parseWav(src(buildWav(1, 8, 1, 8000, ByteArray(5)))).format)
        assertEquals(SampleFormat.S32, parseWav(src(buildWav(1, 32, 1, 8000, ByteArray(8)))).format)
    }

    @Test fun extensibleFormat() {
        assertEquals(SampleFormat.S24_PACKED, parseWav(src(buildWav(0xFFFE, 24, 2, 48000, ByteArray(60)))).format)
        assertEquals(SampleFormat.F32, parseWav(src(buildWav(0xFFFE, 32, 1, 48000, ByteArray(8), subFormat = 3))).format)
    }

    @Test fun skipsOddLengthListChunkBeforeFmt() {
        val list = ByteArrayOutputStream().apply { tag("LIST"); le32(5); write(byteArrayOf(1, 2, 3, 4, 5)); write(0) }.toByteArray()
        val i = parseWav(src(buildWav(1, 16, 1, 16000, ByteArray(20), extraChunksBeforeFmt = list)))
        assertEquals(10L, i.frameCount)
        assertEquals(12L + 14 + 24 + 8, i.dataOffset)
    }

    @Test fun dataSizeZeroOrFFFFFFFFUsesFileSize() {
        for (field in listOf(0L, 0xFFFFFFFFL)) {
            val i = parseWav(src(buildWav(1, 16, 2, 48000, ByteArray(403), dataSizeField = field)))
            assertEquals("field=$field", 100L, i.frameCount) // 403/4，末尾不完整帧丢掉
        }
    }

    @Test fun dataSizeLargerThanFileIsClamped() {
        val i = parseWav(src(buildWav(1, 16, 1, 48000, ByteArray(100), dataSizeField = 10_000)))
        assertEquals(50L, i.frameCount)
    }

    @Test(expected = UnsupportedAudioException::class) fun adpcmRejected() {
        parseWav(src(buildWav(2, 4, 1, 8000, ByteArray(10))))
    }

    @Test(expected = UnsupportedAudioException::class) fun notRiff() {
        parseWav(src(buildWav(1, 16, 1, 8000, ByteArray(10), riff = "RIFX")))
    }

    @Test(expected = UnsupportedAudioException::class) fun absurdChannelCountRejected() {
        // 损坏的头：20000 声道 × 32 bit，一帧超过读缓冲，曾导致解码死循环
        parseWav(src(buildWav(1, 32, 20000, 48000, ByteArray(10))))
    }

    @Test(expected = UnsupportedAudioException::class) fun truncatedHeader() {
        parseWav(src("RIFF".toByteArray()))
    }
}
