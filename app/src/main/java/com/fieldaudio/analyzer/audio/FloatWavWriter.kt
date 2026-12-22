package com.fieldaudio.analyzer.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 流式写多声道 32 bit 浮点 WAV（解码压缩格式的临时文件用）。
 * 先写占位文件头，[finish] 时回填长度；没 finish 就 [close] 视为失败，删除文件。
 */
class FloatWavWriter(private val file: File, private val sampleRate: Int, private val channels: Int) : AutoCloseable {
    private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
    private var buf = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN)
    private var frames = 0L
    private var finished = false

    init { out.write(header(0)) }

    /** 写 [frames] 帧交错样本（interleaved 至少 frames × channels 个）。 */
    fun write(interleaved: FloatArray, frames: Int) {
        val n = frames * channels
        if (buf.capacity() < n * 4) buf = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.clear()
        for (i in 0 until n) buf.putFloat(interleaved[i])
        out.write(buf.array(), 0, n * 4)
        this.frames += frames
    }

    /** 回填长度并关闭，返回总帧数。 */
    fun finish(): Long {
        out.close()
        RandomAccessFile(file, "rw").use { it.seek(0); it.write(header(frames * channels * 4)) }
        finished = true
        return frames
    }

    override fun close() {
        if (finished) return
        runCatching { out.close() }
        file.delete()
    }

    private fun header(dataBytes: Long): ByteArray {
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt((36 + dataBytes).coerceAtMost(0xFFFFFFFFL).toInt())
        b.put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
        b.putShort(3) // WAVE_FORMAT_IEEE_FLOAT
        b.putShort(channels.toShort()).putInt(sampleRate).putInt(sampleRate * channels * 4)
        b.putShort((channels * 4).toShort()).putShort(32)
        b.put("data".toByteArray(Charsets.US_ASCII)).putInt(dataBytes.coerceAtMost(0xFFFFFFFFL).toInt())
        return b.array()
    }
}
