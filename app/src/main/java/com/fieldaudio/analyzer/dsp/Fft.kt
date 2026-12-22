package com.fieldaudio.analyzer.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 实数 FFT（长度 n 为 2 的幂，512..65536）。内部把实数序列打包成 n/2 点复数序列做迭代 radix-2 FFT，
 * 再拆分出实数谱。每个实例带工作缓冲，不可多线程共用；每个线程各建一个。
 */
class RealFft(val n: Int) {
    private val h = n / 2
    private val re = FloatArray(h)
    private val im = FloatArray(h)
    private val bitrev = IntArray(h)
    // n/2 点复数 FFT 的旋转因子 e^{-2πik/(n/2)}，k < n/4
    private val twRe = FloatArray(h / 2)
    private val twIm = FloatArray(h / 2)
    // 拆分用的旋转因子 e^{-2πik/n}，k ≤ n/2
    private val spRe = FloatArray(h + 1)
    private val spIm = FloatArray(h + 1)

    init {
        require(n in 512..65536 && n and (n - 1) == 0) { "FFT 长度必须是 512..65536 之间的 2 的幂" }
        val bits = Integer.numberOfTrailingZeros(h)
        for (i in 0 until h) bitrev[i] = Integer.reverse(i) ushr (32 - bits)
        for (k in 0 until h / 2) { val a = -2 * PI * k / h; twRe[k] = cos(a).toFloat(); twIm[k] = sin(a).toFloat() }
        for (k in 0..h) { val a = -2 * PI * k / n; spRe[k] = cos(a).toFloat(); spIm[k] = sin(a).toFloat() }
    }

    /** out[k] = |X_k|²，k = 0..n/2。input 长度至少 n（只用前 n 个）。 */
    fun magnitudeSquared(input: FloatArray, out: FloatArray) {
        for (m in 0 until h) {
            val j = bitrev[m]
            re[j] = input[2 * m]
            im[j] = input[2 * m + 1]
        }
        var size = 2
        while (size <= h) {
            val halfSize = size / 2
            val step = h / size
            var start = 0
            while (start < h) {
                var t = 0
                for (k in start until start + halfSize) {
                    val wr = twRe[t]; val wi = twIm[t]
                    val l = k + halfSize
                    val xr = re[l] * wr - im[l] * wi
                    val xi = re[l] * wi + im[l] * wr
                    re[l] = re[k] - xr; im[l] = im[k] - xi
                    re[k] += xr; im[k] += xi
                    t += step
                }
                start += size
            }
            size *= 2
        }
        // X[k] = E + W^k·O，E = (Z[k] + conj Z[h-k])/2，O = (Z[k] - conj Z[h-k])/(2i)
        for (k in 0..h) {
            val a = k % h
            val b = (h - k) % h
            val zr = re[a]; val zi = im[a]
            val cr = re[b]; val ci = -im[b]
            val er = (zr + cr) * 0.5f; val ei = (zi + ci) * 0.5f
            val dr = zr - cr; val di = zi - ci
            val pr = di * 0.5f; val pi = -dr * 0.5f
            val xr = er + spRe[k] * pr - spIm[k] * pi
            val xi = ei + spRe[k] * pi + spIm[k] * pr
            out[k] = xr * xr + xi * xi
        }
    }
}
