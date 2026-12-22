package com.fieldaudio.analyzer.audio

private const val BUF_BYTES = 64 * 1024
private const val INV_2_7 = 1f / 128f
private const val INV_2_15 = 1f / 32768f
private const val INV_2_23 = 1.0 / 8388608.0
private const val INV_2_31 = 1.0 / 2147483648.0

/**
 * 从文件按需读取并解码某一个声道。输出范围 [-1, 1)：整数除以 2^(bits-1)（U8 先减 128），
 * 24-in-32 左对齐取高 24 位、右对齐取低 24 位并符号扩展，F32 原值。
 * 可被多个线程同时调用（读缓冲按线程分配）。
 */
class SampleReader(val src: ByteSource, val info: AudioInfo) {

    private val buf = ThreadLocal.withInitial { ByteArray(BUF_BYTES) }

    /** 从 [startFrame] 起读 [count] 帧的 [channel] 声道到 out[0..]，返回实际读到的帧数（越过末尾时变少）。 */
    fun readChannel(channel: Int, startFrame: Long, count: Int, out: FloatArray): Int {
        require(channel in 0 until info.channels) { "声道 $channel 超出范围" }
        if (startFrame < 0 || startFrame >= info.frameCount || count <= 0) return 0
        val total = minOf(count.toLong(), info.frameCount - startFrame, out.size.toLong()).toInt()
        val block = info.blockAlign
        val bytes = buf.get()!!
        val framesPerChunk = maxOf(1, BUF_BYTES / block) // 声道数已限制在 64 内，一帧最多 256 字节
        val sampleOff = channel * info.format.bytes
        var done = 0
        while (done < total) {
            val n = minOf(framesPerChunk, total - done)
            val pos = info.dataOffset + (startFrame + done) * block
            val got = src.readFully(pos, bytes, 0, n * block) / block
            for (i in 0 until got) out[done + i] = decode(bytes, i * block + sampleOff)
            done += got
            if (got < n) break
        }
        return done
    }

    private fun decode(b: ByteArray, off: Int): Float {
        val fmt = info.format
        val raw = rawInt(b, off, fmt.bytes, info.bigEndian)
        return when (fmt) {
            SampleFormat.U8 -> (raw - 128) * INV_2_7
            SampleFormat.S16 -> raw.toShort() * INV_2_15
            SampleFormat.S24_PACKED, SampleFormat.S24_IN_32_RIGHT -> (((raw shl 8) shr 8) * INV_2_23).toFloat()
            SampleFormat.S24_IN_32_LEFT -> ((raw shr 8) * INV_2_23).toFloat()
            SampleFormat.S32 -> (raw * INV_2_31).toFloat()
            SampleFormat.F32 -> Float.fromBits(raw)
        }
    }

    private fun rawInt(b: ByteArray, off: Int, n: Int, bigEndian: Boolean): Int {
        var v = 0
        for (i in 0 until n) {
            val byte = b[if (bigEndian) off + n - 1 - i else off + i].toInt() and 0xFF
            v = v or (byte shl (8 * i))
        }
        return v
    }
}
