package com.fieldaudio.analyzer.desktop

import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

private fun db(d: Double) = 10.0.pow(d / 20)

/** 合成信号：底噪 + 1 s 起 6 s 对数扫频（+ 可选 50 Hz 嗡声）。每次调用按采样顺序取噪声（同一 seed 可复现）。 */
fun signal(seed: Long, noiseDb: Double = -70.0, humDb: Double? = null, delay: Double = 0.12): (Double) -> Double {
    val r = java.util.Random(seed)
    val f0 = 50.0; val f1 = 15000.0; val T = 6.0; val k = ln(f1 / f0) / T
    return { t ->
        var x = r.nextGaussian() * db(noiseDb)
        val tt = t - 1 - delay
        if (tt in 0.0..T) x += 0.5 * sin(2 * PI * f0 * (exp(k * tt) - 1) / k)
        if (humDb != null) x += db(humDb) * sin(2 * PI * 50 * t)
        x
    }
}

/** 写 10 s 单声道测试文件。 */
fun wav(dir: File, name: String, rate: Int = 48000, sig: (Double) -> Double): File =
    File(dir, name).also { writeTestWav(it, rate, 10.0, sig) }
