package com.fieldaudio.analyzer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** 绘图区两侧留白：左侧放纵轴刻度，右侧放色标；两者也让绘图区离开屏幕边缘的系统手势区。 */
object PlotDims {
    val Left = 44.dp
    val Right = 34.dp
    val Ruler = 20.dp
}

val AxisLabelStyle = TextStyle(color = Palette.TextDim, fontSize = 10.sp)

fun niceStep(raw: Double): Double {
    if (raw <= 0 || raw.isNaN()) return 1.0
    val p = 10.0.pow(floor(log10(raw)))
    val m = raw / p
    return p * when { m < 1.5 -> 1.0; m < 3.5 -> 2.0; m < 7.5 -> 5.0; else -> 10.0 }
}

/** 线性刻度：[lo, hi] 内约 [target] 个整齐刻度。 */
fun linearTicks(lo: Double, hi: Double, target: Int): List<Double> {
    if (hi <= lo) return emptyList()
    val step = niceStep((hi - lo) / target)
    val out = ArrayList<Double>()
    var v = ceil(lo / step) * step
    while (v <= hi + step * 1e-9 && out.size < 100) { out += if (abs0(v, step)) 0.0 else v; v += step }
    return out
}

private fun abs0(v: Double, step: Double) = kotlin.math.abs(v) < step * 1e-6

/** 对数刻度：跨度大时用 1-2-5 × 10ⁿ，跨度窄时退回线性整齐值。 */
fun logTicks(lo: Double, hi: Double, target: Int): List<Double> {
    if (hi <= lo || lo <= 0) return emptyList()
    if (hi / lo < 4) return linearTicks(lo, hi, target)
    for (ms in listOf(listOf(1.0, 2.0, 5.0), listOf(1.0, 3.0), listOf(1.0))) {
        val out = ArrayList<Double>()
        var dec = 10.0.pow(floor(log10(lo)))
        while (dec <= hi) {
            for (m in ms) { val v = m * dec; if (v in lo..hi) out += v }
            dec *= 10
        }
        if (out.size <= target + 1) return out
    }
    return emptyList()
}

fun fmtHzTick(hz: Double): String = when {
    hz >= 1000 -> { val k = hz / 1000; if (k == floor(k)) "%.0fk".format(k) else if (k * 10 == floor(k * 10)) "%.1fk".format(k) else "%.2fk".format(k) }
    hz == floor(hz) -> "%.0f".format(hz)
    else -> "%.1f".format(hz)
}

/** 时间刻度文本：按步长决定小数位。 */
fun fmtTimeTick(sec: Double, step: Double): String {
    val dec = when { step >= 1 -> 0; step >= 0.1 -> 1; step >= 0.01 -> 2; step >= 0.001 -> 3; else -> 4 }
    if (sec >= 60) {
        val m = floor(sec / 60).toInt()
        val s = sec - m * 60
        return "%d:%0${dec + 3 - if (dec == 0) 1 else 0}.${dec}f".format(m, s)
    }
    return "%.${dec}f".format(sec)
}

/** 在 x 处画居中文本，限制在 [0, maxX] 内。 */
fun DrawScope.labelCenteredX(m: TextMeasurer, text: String, x: Float, y: Float, style: TextStyle = AxisLabelStyle) {
    val t = m.measure(text, style)
    val left = (x - t.size.width / 2f).coerceIn(0f, (size.width - t.size.width).coerceAtLeast(0f))
    drawText(t, topLeft = Offset(left, y))
}

/** 在 y 处画右对齐（贴 [right]）且垂直居中的文本。 */
fun DrawScope.labelRightAt(m: TextMeasurer, text: String, right: Float, y: Float, style: TextStyle = AxisLabelStyle) {
    val t = m.measure(text, style)
    val top = (y - t.size.height / 2f).coerceIn(0f, (size.height - t.size.height).coerceAtLeast(0f))
    drawText(t, topLeft = Offset(right - t.size.width, top))
}

/** 时间刻度尺（画在单独的刻度条 Canvas 里，x 与绘图区对齐：左边偏移 [left]，宽 [plotW]）。 */
fun DrawScope.drawTimeRuler(m: TextMeasurer, vp: TimeViewport, rate: Int, left: Float, plotW: Float) {
    val s0 = vp.start / rate; val s1 = (vp.start + vp.visible) / rate
    val target = (plotW / 70.dp.toPx()).toInt().coerceAtLeast(2)
    val step = niceStep((s1 - s0) / target)
    for (t in linearTicks(s0, s1, target)) {
        val x = left + ((t - s0) / (s1 - s0) * plotW).toFloat()
        drawLine(Palette.GridStrong, Offset(x, 0f), Offset(x, 4.dp.toPx()), 1f)
        labelCenteredX(m, fmtTimeTick(t, step), x, 4.dp.toPx())
    }
    labelRightAt(m, "s", left - 6.dp.toPx(), size.height / 2)
}

fun DrawScope.hGrid(y: Float, color: Color = Palette.Grid) = drawLine(color, Offset(0f, y), Offset(size.width, y), 1f)
fun DrawScope.vGrid(x: Float, color: Color = Palette.Grid) = drawLine(color, Offset(x, 0f), Offset(x, size.height), 1f)
