package com.fieldaudio.analyzer.ui

import kotlin.math.exp
import kotlin.math.ln

/** 轴的允许范围：[lo, hi] 之内，跨度不小于 [minSpan]；对数轴下限不低于 [logFloor]。 */
data class AxisLimits(val lo: Double, val hi: Double, val minSpan: Double, val logFloor: Double = 1.0) {
    fun low(log: Boolean) = if (log) maxOf(lo, logFloor) else lo
}

/**
 * 一条数值轴（频率或 dB）的可见范围，不可变。t ∈ [0, 1] 是沿轴的位置比例（0 = lo 端）。
 * 对数模式下缩放和平移都在对数空间里做，手指下的数值保持不动。
 */
data class AxisRange(val lo: Double, val hi: Double) {

    fun value(t: Double, log: Boolean): Double =
        if (log) exp(u(lo, true) + t * (u(hi, true) - u(lo, true))) else lo + t * (hi - lo)

    fun fraction(v: Double, log: Boolean): Double {
        val a = u(lo, log); val b = u(hi, log)
        return if (b == a) 0.0 else (u(v, log) - a) / (b - a)
    }

    /** factor > 1 放大；位置 anchorT 处的数值保持不动。 */
    fun zoom(factor: Double, anchorT: Double, log: Boolean, lim: AxisLimits): AxisRange {
        if (factor <= 0.0) return this
        val a = u(lo, log); val b = u(hi, log)
        val anchor = a + anchorT * (b - a)
        val span = (b - a) / factor
        return fromU(anchor - anchorT * span, anchor - anchorT * span + span, log, lim)
    }

    /** 窗口向高端移动 dt 个跨度（dt 可为负）。 */
    fun pan(dt: Double, log: Boolean, lim: AxisLimits): AxisRange {
        val a = u(lo, log); val b = u(hi, log)
        val d = dt * (b - a)
        return fromU(a + d, b + d, log, lim)
    }

    fun clamp(log: Boolean, lim: AxisLimits): AxisRange = fromU(u(lo, log, lim), u(hi, log, lim), log, lim)

    private fun fromU(a0: Double, b0: Double, log: Boolean, lim: AxisLimits): AxisRange {
        val minU = u(lim.low(log), log); val maxU = u(lim.hi, log)
        val minSpanU = if (log) ln(1.0 + lim.minSpan / lim.low(true)).coerceAtMost(maxU - minU)
            else lim.minSpan.coerceAtMost(maxU - minU)
        var a = a0; var b = b0
        if (b - a < minSpanU) { val m = (a + b) / 2; a = m - minSpanU / 2; b = m + minSpanU / 2 }
        if (b - a > maxU - minU) { a = minU; b = maxU }
        if (a < minU) { b += minU - a; a = minU }
        if (b > maxU) { a -= b - maxU; b = maxU }
        return AxisRange(back(a.coerceAtLeast(minU), log), back(b, log))
    }

    private fun u(v: Double, log: Boolean, lim: AxisLimits? = null): Double {
        val x = if (log && lim != null) v.coerceAtLeast(lim.low(true)) else v
        return if (log) ln(x.coerceAtLeast(1e-9)) else x
    }

    private fun back(x: Double, log: Boolean) = if (log) exp(x) else x
}
