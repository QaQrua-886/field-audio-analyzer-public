package com.fieldaudio.analyzer.desktop

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** 写 16 位 PCM WAV；[ch] 每个声道一个函数（t 秒 → −1..1）。 */
fun writeTestWav(f: File, rate: Int, sec: Double, vararg ch: (Double) -> Double) {
    val n = (rate * sec).toInt(); val c = ch.size
    val data = ByteBuffer.allocate(n * c * 2).order(ByteOrder.LITTLE_ENDIAN)
    for (i in 0 until n) for (k in 0 until c) data.putShort((ch[k](i.toDouble() / rate).coerceIn(-1.0, 1.0) * 32767).roundToInt().toShort())
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVE".toByteArray())
    h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(c.toShort()).putInt(rate).putInt(rate * c * 2).putShort((c * 2).toShort()).putShort(16)
    h.put("data".toByteArray()).putInt(data.capacity())
    f.outputStream().use { it.write(h.array()); it.write(data.array()) }
}
