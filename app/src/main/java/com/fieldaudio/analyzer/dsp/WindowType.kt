package com.fieldaudio.analyzer.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** 与 Adobe Audition 频率分析一致的窗函数选项。 */
enum class WindowType(val label: String) {
    TRIANGULAR("Triangular"),
    HAMMING("Hamming"),
    HANN("Hann"),
    BLACKMAN("Blackman"),
    BLACKMAN_HARRIS("Blackman-Harris"),
    WELCH("Welch");

    companion object {
        val DEFAULT = BLACKMAN_HARRIS
    }
}

/** 周期形式的窗（适合 FFT 分析），长度 [n]，w[n/2] = 1。 */
fun makeWindow(type: WindowType, n: Int): FloatArray {
    val half = n / 2.0
    return FloatArray(n) { i ->
        val x = 2 * PI * i / n
        when (type) {
            WindowType.TRIANGULAR -> 1 - abs(i / half - 1)
            WindowType.HAMMING -> 0.54 - 0.46 * cos(x)
            WindowType.HANN -> 0.5 - 0.5 * cos(x)
            WindowType.BLACKMAN -> 0.42 - 0.5 * cos(x) + 0.08 * cos(2 * x)
            // 4 项 92 dB Blackman-Harris
            WindowType.BLACKMAN_HARRIS -> 0.35875 - 0.48829 * cos(x) + 0.14128 * cos(2 * x) - 0.01168 * cos(3 * x)
            WindowType.WELCH -> { val t = (i - half) / half; 1 - t * t }
        }.toFloat()
    }
}
