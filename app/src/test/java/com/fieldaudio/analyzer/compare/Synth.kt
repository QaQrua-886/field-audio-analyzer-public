package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/** 测试用合成信号：按帧号计算样本，不占内存。 */
class FnSource(val len: Long, val f: (Long) -> Float) : ChannelSource {
    override fun read(startFrame: Long, count: Int, out: FloatArray): Int {
        if (startFrame >= len || startFrame < 0) return 0
        val n = minOf(count.toLong(), len - startFrame).toInt()
        for (i in 0 until n) out[i] = f(startFrame + i)
        return n
    }
}

fun db(v: Double) = 10.0.pow(v / 20)

/** 确定性白噪声（按帧号哈希，任意位置可读，可重复）。 */
fun noise(seed: Long, levelDb: Double): (Long) -> Float {
    val a = db(levelDb) * 1.7320508 // 均匀分布 ±a 的 RMS = a/√3
    return { p ->
        var x = p * 6364136223846793005L + seed * 1442695040888963407L
        x = x xor (x ushr 33); x *= -0x4b47d5b1b1e1b7bL; x = x xor (x ushr 29)
        ((x ushr 11).toDouble() / (1L shl 53) * 2 - 1).times(a).toFloat()
    }
}

fun tone(rate: Int, hz: Double, levelDb: Double): (Long) -> Float = { p -> (db(levelDb) * 1.41421356 * sin(2 * PI * hz * p / rate)).toFloat() }

/** [startSec, startSec+durSec) 内的指数扫频，峰值 [ampDb] dBFS。 */
fun sweep(rate: Int, startSec: Double, durSec: Double, f0: Double = 100.0, f1: Double = 8000.0, ampDb: Double = -6.0): (Long) -> Float {
    val k = ln(f1 / f0)
    return { p ->
        val t = p.toDouble() / rate - startSec
        if (t < 0 || t >= durSec) 0f else (db(ampDb) * sin(2 * PI * f0 * durSec / k * (exp(t / durSec * k) - 1))).toFloat()
    }
}

/** [startSec, startSec+durSec) 内为 [g]，其余 0。 */
fun gate(rate: Int, startSec: Double, durSec: Double, g: (Long) -> Float): (Long) -> Float = { p ->
    val t = p.toDouble() / rate
    if (t >= startSec && t < startSec + durSec) g(p) else 0f
}

fun sum(vararg fs: (Long) -> Float): (Long) -> Float = { p -> var s = 0f; for (f in fs) s += f(p); s }

/** 整体延后 [delaySec]（帧号按采样率换算，可为负）。 */
fun delayed(rate: Int, delaySec: Double, f: (Long) -> Float): (Long) -> Float {
    val d = delaySec * rate
    return { p -> val q = p - d; val i = kotlin.math.floor(q).toLong(); if (i < 0) 0f else f(i) }
}
