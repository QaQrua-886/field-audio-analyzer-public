package com.fieldaudio.analyzer.audio

private const val TAG_PCM = 1
private const val TAG_FLOAT = 3
private const val TAG_EXTENSIBLE = 0xFFFE
private const val SIZE_UNKNOWN = 0xFFFFFFFFL
const val MAX_CHANNELS = 64

/**
 * 解析 RIFF/WAVE 头。
 *
 * 兼容现场设备常见的不规范写法：fmt 前有 LIST 等 chunk、chunk 长度为奇数（补 1 字节）、
 * data 长度写成 0 或 0xFFFFFFFF（录音中断）、data 长度超出文件大小。这些情况下 data 长度按实际文件大小截取。
 */
fun parseWav(src: ByteSource): AudioInfo {
    val head = ByteArray(12)
    if (src.readFully(0, head) < 12) throw UnsupportedAudioException("文件太短，不是 WAV")
    if (ascii(head, 0) != "RIFF" || ascii(head, 8) != "WAVE") throw UnsupportedAudioException("不是 RIFF/WAVE 文件")

    var fmt: Fmt? = null
    var dataStart = -1L
    var dataLenField = 0L
    var pos = 12L
    val hdr = ByteArray(8)
    while (pos + 8 <= src.size) {
        if (src.readFully(pos, hdr) < 8) break
        val id = ascii(hdr, 0)
        val len = u32(hdr, 4)
        val body = pos + 8
        when (id) {
            "fmt " -> fmt = readFmt(src, body, len)
            "data" -> { dataStart = body; dataLenField = len }
        }
        if (fmt != null && dataStart >= 0) break
        if (id == "data" && (len == 0L || len == SIZE_UNKNOWN)) break // 长度未知，后面不可能再有 chunk
        pos = body + len + (len and 1L)
    }
    val f = fmt ?: throw UnsupportedAudioException("缺少 fmt 块")
    if (dataStart < 0) throw UnsupportedAudioException("缺少 data 块")

    val available = src.size - dataStart
    val dataLen = if (dataLenField == 0L || dataLenField == SIZE_UNKNOWN || dataLenField > available) available else dataLenField
    val info = AudioInfo(f.rate, f.channels, f.format, bigEndian = false, dataOffset = dataStart, frameCount = 0)
    return info.copy(frameCount = maxOf(0L, dataLen) / info.blockAlign)
}

private class Fmt(val rate: Int, val channels: Int, val format: SampleFormat)

private fun readFmt(src: ByteSource, pos: Long, len: Long): Fmt {
    if (len < 16) throw UnsupportedAudioException("fmt 块长度不足")
    val b = ByteArray(minOf(len, 40L).toInt())
    if (src.readFully(pos, b) < 16) throw UnsupportedAudioException("fmt 块被截断")
    var tag = u16(b, 0)
    val channels = u16(b, 2)
    val rate = u32(b, 4)
    val blockAlign = u16(b, 12)
    val bits = u16(b, 14)
    if (tag == TAG_EXTENSIBLE) {
        if (b.size < 26) throw UnsupportedAudioException("extensible 头被截断")
        tag = u16(b, 24) // SubFormat GUID 的前两个字节就是实际格式码
    }
    if (channels <= 0) throw UnsupportedAudioException("声道数为 0")
    if (channels > MAX_CHANNELS) throw UnsupportedAudioException("声道数 $channels 不合理，文件头可能损坏")
    if (rate <= 0 || rate > Int.MAX_VALUE) throw UnsupportedAudioException("采样率无效：$rate")
    val format = when (tag) {
        TAG_PCM -> when (bits) {
            8 -> SampleFormat.U8
            16 -> SampleFormat.S16
            // 个别设备写 24 bit 但每样本占 4 字节：按 WAV 惯例视为左对齐 24-in-32
            24 -> if (blockAlign == channels * 4) SampleFormat.S24_IN_32_LEFT else SampleFormat.S24_PACKED
            32 -> SampleFormat.S32
            else -> throw UnsupportedAudioException("不支持 $bits bit 整数 PCM")
        }
        TAG_FLOAT -> if (bits == 32) SampleFormat.F32 else throw UnsupportedAudioException("不支持 $bits bit 浮点")
        else -> throw UnsupportedAudioException("不支持的编码格式（0x${tag.toString(16)}），只支持 PCM 和 32 bit 浮点")
    }
    return Fmt(rate.toInt(), channels, format)
}

private fun ascii(b: ByteArray, off: Int) = String(b, off, 4, Charsets.US_ASCII)
private fun u16(b: ByteArray, off: Int) = (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
private fun u32(b: ByteArray, off: Int): Long =
    (0 until 4).fold(0L) { acc, i -> acc or ((b[off + i].toLong() and 0xFF) shl (8 * i)) }
