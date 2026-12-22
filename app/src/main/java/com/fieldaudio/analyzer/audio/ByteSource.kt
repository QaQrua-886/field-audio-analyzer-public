package com.fieldaudio.analyzer.audio

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** 可随机读取的字节来源。实现必须支持多线程并发读取。 */
interface ByteSource {
    val size: Long

    /** 从 [pos] 读最多 [len] 字节到 dst[off..]，返回实际读到的字节数；到文件末尾返回 0。 */
    fun read(pos: Long, dst: ByteArray, off: Int, len: Int): Int
}

/** 循环读取直到读满或到达末尾，返回实际读到的字节数。 */
fun ByteSource.readFully(pos: Long, dst: ByteArray, off: Int = 0, len: Int = dst.size - off): Int {
    var done = 0
    while (done < len) {
        val n = read(pos + done, dst, off + done, len - done)
        if (n <= 0) break
        done += n
    }
    return done
}

class ByteArraySource(private val bytes: ByteArray) : ByteSource {
    override val size: Long get() = bytes.size.toLong()

    override fun read(pos: Long, dst: ByteArray, off: Int, len: Int): Int {
        if (pos >= bytes.size || pos < 0) return 0
        val n = minOf(len.toLong(), bytes.size - pos).toInt()
        System.arraycopy(bytes, pos.toInt(), dst, off, n)
        return n
    }
}

/** 基于 FileChannel 的定位读取（positional read 不改变通道位置，可并发）。 */
class FileChannelSource(private val ch: FileChannel) : ByteSource {
    override val size: Long = ch.size()

    override fun read(pos: Long, dst: ByteArray, off: Int, len: Int): Int {
        if (pos >= size || pos < 0) return 0
        val n = ch.read(ByteBuffer.wrap(dst, off, len), pos)
        return if (n < 0) 0 else n
    }
}
