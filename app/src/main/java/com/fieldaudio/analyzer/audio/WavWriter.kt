package com.fieldaudio.analyzer.audio

import java.io.BufferedOutputStream
import java.io.OutputStream
import kotlin.math.roundToLong

private const val CHUNK_FRAMES = 4096

/** 保存用的格式：24-in-32 存成紧凑 24 bit，其余保持源格式。 */
fun outputFormatFor(src: SampleFormat): SampleFormat = when (src) {
    SampleFormat.S24_IN_32_LEFT, SampleFormat.S24_IN_32_RIGHT -> SampleFormat.S24_PACKED
    else -> src
}

/**
 * 写单声道小端 WAV。样本由 [fill] 分块提供（每块最多 4096 帧），值域 [-1, 1)。
 * 整数格式四舍五入并饱和到满幅；F32 原样写入（允许超过 ±1）。
 * 不关闭 [out]。
 */
fun writeMonoWav(
    out: OutputStream,
    sampleRate: Int,
    format: SampleFormat,
    frameCount: Long,
    fill: (startFrame: Long, buf: FloatArray, n: Int) -> Unit,
) {
    val o = BufferedOutputStream(out, 64 * 1024)
    val pad = writeMonoHeader(o, sampleRate, format, frameCount)
    val bytes = format.bytes
    val samples = FloatArray(CHUNK_FRAMES)
    val enc = ByteArray(CHUNK_FRAMES * bytes)
    var done = 0L
    while (done < frameCount) {
        val n = minOf(CHUNK_FRAMES.toLong(), frameCount - done).toInt()
        fill(done, samples, n)
        for (i in 0 until n) encode(samples[i], format, enc, i * bytes)
        o.write(enc, 0, n * bytes)
        done += n
    }
    if (pad == 1L) o.write(0)
    o.flush()
}

internal fun writeMonoHeader(o: OutputStream, sampleRate: Int, format: SampleFormat, frameCount: Long): Long {
    require(format == outputFormatFor(format)) { "不能直接写 $format，先用 outputFormatFor 转换" }
    val bytes = format.bytes
    val dataSize = frameCount * bytes
    require(dataSize <= 0xFFFFFFFFL - 64) { "文件超过 4 GB，WAV 无法保存" }
    val pad = dataSize and 1L
    val isFloat = format == SampleFormat.F32
    // 浮点 WAV 按规范写 18 字节 fmt（cbSize=0）+ fact 块；整数用标准 16 字节 fmt
    val fmtSize = if (isFloat) 18 else 16
    val factSize = if (isFloat) 12 else 0
    val riffSize = 4 + (8 + fmtSize) + factSize + 8 + dataSize + pad

    val h = Header()
    h.tag("RIFF"); h.u32(riffSize); h.tag("WAVE")
    h.tag("fmt "); h.u32(fmtSize.toLong())
    h.u16(if (isFloat) 3 else 1); h.u16(1); h.u32(sampleRate.toLong()); h.u32(sampleRate.toLong() * bytes)
    h.u16(bytes); h.u16(bytes * 8)
    if (isFloat) { h.u16(0); h.tag("fact"); h.u32(4); h.u32(frameCount) }
    h.tag("data"); h.u32(dataSize)
    o.write(h.buf, 0, h.len)
    return pad
}

private fun encode(v: Float, format: SampleFormat, b: ByteArray, off: Int) {
    if (format == SampleFormat.F32) { putLe(v.toRawBits().toLong(), b, off, 4); return }
    val bits = format.bytes * 8
    val full = 1L shl (bits - 1)
    val q = if (v.isNaN()) 0L else (v.toDouble() * full).roundToLong().coerceIn(-full, full - 1)
    if (format == SampleFormat.U8) b[off] = (q + 128).toByte() else putLe(q, b, off, format.bytes)
}

private fun putLe(v: Long, b: ByteArray, off: Int, n: Int) {
    for (i in 0 until n) b[off + i] = ((v ushr (8 * i)) and 0xFF).toByte()
}

private class Header {
    val buf = ByteArray(64)
    var len = 0
    fun tag(s: String) { for (c in s) buf[len++] = c.code.toByte() }
    fun u16(v: Int) { putLe(v.toLong(), buf, len, 2); len += 2 }
    fun u32(v: Long) { putLe(v, buf, len, 4); len += 4 }
}
