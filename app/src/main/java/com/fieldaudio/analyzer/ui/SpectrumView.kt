package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.DiffCurve
import com.fieldaudio.analyzer.dsp.Reading
import com.fieldaudio.analyzer.dsp.peakReadout
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln

/** 频率轴映射：x（绘图区内像素）↔ 频率。 */
private class FreqAxis(val fMin: Double, val fMax: Double, val log: Boolean, val width: Float) {
    fun hz(x: Float): Double {
        val t = (x / width).toDouble().coerceIn(0.0, 1.0)
        return if (log) exp(ln(fMin) + t * (ln(fMax) - ln(fMin))) else fMin + t * (fMax - fMin)
    }
    fun x(hz: Double): Float {
        val t = if (log) (ln(hz.coerceAtLeast(fMin)) - ln(fMin)) / (ln(fMax) - ln(fMin)) else (hz - fMin) / (fMax - fMin)
        return (t * width).toFloat()
    }
}

/**
 * FFT 平均谱视图：实时曲线、保持快照及实时文件相对基准的差值。
 * 单击放光标，长按拖动连续读数；单指拖动平移（横向频率、纵向 dB），双指横向张合缩放频率、纵向张合缩放 dB；
 * 底部频率刻度、左侧 dB 刻度上拖动 / 张合只动该轴，双击复位。
 */
@Composable
fun SpectrumView(vm: AppViewModel, modifier: Modifier = Modifier) {
    // 已显示文件的谱（按编号），每个文件一条曲线
    val specs = vm.roster.shownIds.mapNotNull { id -> vm.spectra[id]?.let { id to it } }
    val diffs = if (vm.fftShowDiff) vm.diffs else emptyMap()
    val cmp: DiffCurve? = vm.diffs.values.firstOrNull { it.rateMismatch }
    val settings by vm.fftSettings.collectAsState()
    var cursorHz by rememberSaveable { mutableStateOf<Double?>(null) }
    val measurer = rememberTextMeasurer()
    val logFreq = vm.fftLogFreq

    val held = vm.holds.visible
    val curves = specs.map { it.second } + held.map { it.spectrum }
    val fMax = curves.maxOfOrNull { it.binHz * it.db.lastIndex }
    val sources = specs.mapNotNull { (id, s) ->
        val slot = vm.slots[id] ?: return@mapNotNull null
        if (vm.spectrumBusy[id] == true) return@mapNotNull null
        val (start, end) = slot.exportFrames()
        val channel = if (slot.info.channels > 1) " · 声道 " + (slot.channel + 1) else ""
        HoldSource("#" + id.label, slot.name + channel + " · " + fmtTime(start, slot.sampleRate) +
            "–" + fmtTime(end, slot.sampleRate), s)
    }
    // 每次光标或数据变化只算一次读数，绘图和读数文字共用
    val readings = remember(specs, cursorHz) {
        cursorHz?.let { hz -> Readings(hz, specs.filter { hz <= it.second.binHz * it.second.db.lastIndex }.map { (id, s) -> id to peakReadout(s, hz) }) }
    }

    Column(modifier) {
        FftHolds(vm.holds, { vm.holds = it }, sources, readings?.let { it.items.firstOrNull()?.second?.freqHz ?: it.hz })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (fMax == null) {
                EmptyHint(if (vm.holds.entries.isNotEmpty()) "点 H 编号显示保持曲线" else if (vm.slots.isEmpty()) "打开文件后显示 FFT 平均谱" else "正在计算 FFT…", Modifier.fillMaxSize())
            } else {
                val binHz = curves.minOf { it.binHz }
                val fLim = AxisLimits(0.0, fMax, minSpan = maxOf(1.0, binHz * 4), logFloor = maxOf(5.0, binHz))
                fun fRange() = (vm.fftFreq ?: AxisRange(fLim.low(logFreq), fMax)).clamp(logFreq, fLim)
                fun dRange() = vm.fftDb.clamp(false, DB_LIMITS)
                val fr = fRange(); val dr = dRange()
                var plot by remember { mutableStateOf(IntSize.Zero) }
                val pw = { plot.width.toFloat().coerceAtLeast(1f) }
                val ph = { plot.height.toFloat().coerceAtLeast(1f) }
                val panF: (Float) -> Unit = { dx -> vm.fftFreq = fRange().pan(-dx / pw().toDouble(), logFreq, fLim) }
                val zoomF: (Float, Float) -> Unit = { f, x -> vm.fftFreq = fRange().zoom(f.toDouble(), x / pw().toDouble(), logFreq, fLim) }
                val cursorAt: (Offset) -> Unit = { p -> cursorHz = fRange().value((p.x / pw()).toDouble().coerceIn(0.0, 1.0), logFreq) }
                fun spec(withY: Boolean) = PlotGestureSpec(
                    onTap = cursorAt,
                    onPan = { dx, dy -> panF(dx); if (withY) vm.fftDb = dRange().pan(dy / ph().toDouble(), false, DB_LIMITS) },
                    onZoom = { fx, fy, c ->
                        if (fx != 1f) zoomF(fx, c.x)
                        if (withY && fy != 1f) vm.fftDb = dRange().zoom(fy.toDouble(), 1.0 - c.y / ph(), false, DB_LIMITS)
                    },
                    longPress = cursorAt,
                    drag = cursorAt,
                )
                val xOf = { hz: Double, w: Float -> (fr.fraction(hz, logFreq) * w).toFloat() }
                val cursorX = readings?.let { r -> r.items.firstOrNull()?.second?.freqHz ?: r.hz }

                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        Canvas(Modifier.width(PlotDims.Left).fillMaxHeight().axisGestures(
                            vertical = true,
                            onPan = { d -> vm.fftDb = dRange().pan(d / ph().toDouble(), false, DB_LIMITS) },
                            onZoom = { f, y -> vm.fftDb = dRange().zoom(f.toDouble(), 1.0 - y / ph(), false, DB_LIMITS) },
                            onReset = { vm.fftDb = FFT_DB_DEFAULT },
                        )) {
                            val h = size.height
                            for (g in linearTicks(dr.lo, dr.hi, (h / 36.dp.toPx()).toInt().coerceAtLeast(2))) {
                                labelRightAt(measurer, "%.0f".format(g), size.width - 6.dp.toPx(), ((1 - dr.fraction(g, false)) * h).toFloat())
                            }
                            labelRightAt(measurer, "dBFS", size.width - 6.dp.toPx(), 6.dp.toPx(), AxisLabelStyle.copy(color = Palette.A, fontSize = 9.sp))
                        }
                        Canvas(Modifier.weight(1f).fillMaxHeight().background(Palette.PlotBg)
                            .onSizeChanged { plot = it }.plotGestures(spec(withY = true))) {
                            val w = size.width; val h = size.height
                            val axis = FreqAxis(fr.lo, fr.hi, logFreq, w)
                            fun yDb(v: Float) = ((1 - dr.fraction(v.toDouble(), false)) * h).toFloat().coerceIn(-2f, h + 2f)
                            for (g in linearTicks(dr.lo, dr.hi, (h / 36.dp.toPx()).toInt().coerceAtLeast(2))) hGrid(yDb(g.toFloat()))
                            for (hz in freqTicksFor(fr, logFreq, w / 56.dp.toPx())) vGrid(xOf(hz, w))
                            clipRect {
                                held.forEach { drawCurve(it.spectrum, axis, 0f, ::yDb, Color(it.argb)) }
                                specs.forEach { (id, s) -> drawCurve(s, axis, 0f, ::yDb, Palette.of(id)) }
                            }
                            cursorX?.let { hz -> val x = xOf(hz, w); if (x in 0f..w) drawLine(Palette.Cursor, Offset(x, 0f), Offset(x, h), 1.5f) }
                            readings?.let { r ->
                                r.items.forEach { (id, it) -> drawCircle(Palette.of(id), 3.5.dp.toPx(), Offset(xOf(it.freqHz, w), yDb(it.db.toFloat()))) }
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                    }
                    if (diffs.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().fillMaxHeight(0.3f).padding(top = 6.dp)) {
                            val maxAbs = (diffs.values.maxOfOrNull { d -> d.diff.maxOfOrNull { abs(it) } ?: 0f } ?: 6f).coerceIn(6f, 60f)
                            val range = ceil(maxAbs / 6f) * 6f
                            Canvas(Modifier.width(PlotDims.Left).fillMaxHeight()) {
                                val h = size.height; val r = size.width - 6.dp.toPx()
                                labelRightAt(measurer, "+%.0f".format(range), r, 6.dp.toPx())
                                labelRightAt(measurer, "0", r, h / 2)
                                labelRightAt(measurer, "-%.0f".format(range), r, h - 6.dp.toPx())
                            }
                            Canvas(Modifier.weight(1f).fillMaxHeight().background(Palette.PlotBg).plotGestures(spec(withY = false))) {
                                val w = size.width; val h = size.height
                                for (hz in freqTicksFor(fr, logFreq, w / 56.dp.toPx())) vGrid(xOf(hz, w))
                                clipRect { diffs.forEach { (id, d) -> drawDiff(d, FreqAxis(fr.lo, fr.hi, logFreq, w), range, Palette.of(id)) } }
                                cursorX?.let { hz -> val x = xOf(hz, w); if (x in 0f..w) drawLine(Palette.Cursor, Offset(x, 0f), Offset(x, h), 1.5f) }
                                drawText(measurer, "− 基准 #${vm.roster.baseline?.label ?: ""}", Offset(6.dp.toPx(), 2.dp.toPx()), style = AxisLabelStyle.copy(color = Palette.Diff))
                            }
                            Spacer(Modifier.width(16.dp))
                        }
                    }
                    Row(Modifier.fillMaxWidth().height(PlotDims.Ruler)) {
                        Canvas(Modifier.width(PlotDims.Left).fillMaxHeight()) { labelRightAt(measurer, "Hz", size.width - 6.dp.toPx(), size.height / 2) }
                        Canvas(Modifier.weight(1f).fillMaxHeight().axisGestures(
                            vertical = false,
                            onPan = panF,
                            onZoom = { f, x -> zoomF(f, x) },
                            onReset = { vm.fftFreq = null },
                        )) {
                            val w = size.width
                            for (hz in freqTicksFor(fr, logFreq, w / 56.dp.toPx())) {
                                val x = xOf(hz, w)
                                drawLine(Palette.GridStrong, Offset(x, 0f), Offset(x, 4.dp.toPx()), 1f)
                                labelCenteredX(measurer, fmtHzTick(hz), x, 4.dp.toPx())
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                    }
                }
                // 图例
                Row(Modifier.align(Alignment.TopStart).padding(start = PlotDims.Left + 6.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    specs.forEach { (id, _) -> SlotBadge(id); Spacer(Modifier.width(4.dp)) }
                }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(end = 16.dp)) {
                OverlayIconButton(AppIcons.Fit, "全部显示", { vm.fftFreq = null; vm.fftDb = FFT_DB_DEFAULT })
                ViewMenu {
                    FreqPresets { hi -> vm.fftFreq = hi?.let { AxisRange(if (logFreq) 5.0 else 0.0, it) }; dismiss() }
                    Divider()
                    Header("显示")
                    Choice("对数频率轴", logFreq) { vm.fftLogFreq = true }
                    Choice("线性频率轴", !logFreq) { vm.fftLogFreq = false }
                    Choice("显示与基准的差值", vm.fftShowDiff) { vm.fftShowDiff = !vm.fftShowDiff }
                    Divider()
                    FftLengthChoices(listOf(1024, 2048, 4096, 8192, 16384, 32768, 65536), settings.n) { vm.setFftSettings(settings.copy(n = it)) }
                    WindowChoices(settings.window) { vm.setFftSettings(settings.copy(window = it)) }
                }
            }
        }
        ReadoutBar(spectrumReadout(vm, cmp, readings))
    }
}

private val DB_LIMITS = AxisLimits(-220.0, 40.0, minSpan = 6.0)

private fun freqTicksFor(r: AxisRange, log: Boolean, target: Float): List<Double> {
    val n = target.toInt().coerceAtLeast(2)
    return if (log) logTicks(r.lo, r.hi, n) else linearTicks(r.lo, r.hi, n)
}

private class Readings(val hz: Double, val items: List<Pair<FileId, Reading>>)

private fun DrawScope.drawCurve(s: AvgSpectrum, axis: FreqAxis, left: Float, yDb: (Float) -> Float, color: Color) {
    val path = Path()
    val cols = axis.width.toInt().coerceAtLeast(1)
    var started = false
    for (x in 0 until cols) {
        val h0 = axis.hz(x.toFloat()); val h1 = axis.hz(x + 1f)
        val k0 = ceil(h0 / s.binHz).toInt(); val k1 = (h1 / s.binHz).toInt()
        val v = if (k1 >= k0 && k0 < s.db.size) {
            // 一个像素覆盖多个频点：取最大值，窄峰不丢
            var m = Float.NEGATIVE_INFINITY
            for (k in k0..minOf(k1, s.db.size - 1)) if (s.db[k] > m) m = s.db[k]
            m
        } else {
            if (h0 / s.binHz > s.db.size - 1) continue
            com.fieldaudio.analyzer.dsp.interp(s, h0)
        }
        val px = left + x; val py = yDb(v)
        if (!started) { path.moveTo(px, py); started = true } else path.lineTo(px, py)
    }
    drawPath(path, color, style = Stroke(1.5f))
}

private fun DrawScope.drawDiff(d: DiffCurve, axis: FreqAxis, range: Float, color: Color) {
    val h = size.height
    fun y(v: Float) = (h / 2 - v / range * h / 2).coerceIn(0f, h)
    drawLine(Palette.GridStrong, Offset(0f, y(0f)), Offset(axis.width, y(0f)), 1f)
    val path = Path()
    var started = false
    val binHz = if (d.freqHz.size > 1) d.freqHz[1] - d.freqHz[0] else 1.0
    for (x in 0 until axis.width.toInt()) {
        val h0 = axis.hz(x.toFloat()); val h1 = axis.hz(x + 1f)
        val k0 = ceil(h0 / binHz).toInt(); val k1 = (h1 / binHz).toInt()
        if (k0 >= d.diff.size) break
        // 差值取绝对值最大的点，正负都保留
        var v = d.diff[minOf(k0, d.diff.size - 1)]
        for (k in k0..minOf(k1, d.diff.size - 1)) if (abs(d.diff[k]) > abs(v)) v = d.diff[k]
        val py = y(v)
        if (!started) { path.moveTo(x.toFloat(), py); started = true } else path.lineTo(x.toFloat(), py)
    }
    drawPath(path, color, style = Stroke(1.5f))
}

private fun spectrumReadout(vm: AppViewModel, cmp: DiffCurve?, rd: Readings?): String {
    val sb = StringBuilder()
    vm.roster.shownIds.forEach { id ->
        val f = if (vm.spectrumBusy[id] == true) "计算中…" else vm.spectra[id]?.let { "${it.frames} 帧" } ?: "—"
        sb.append("#${id.label} $f　")
    }
    if (cmp?.rateMismatch == true) sb.append("\n采样率不同，仅对比 0–%.1f kHz".format(cmp.maxFreqHz / 1000))
    if (rd == null) { sb.append("\n单击 / 长按拖动读数 · 双指缩放 · 拖底部刻度平移频率"); return sb.toString() }
    sb.append("\n")
    rd.items.forEach { (id, r) -> sb.append("#${id.label} ${fmtHz(r.freqHz)} %.1f dB   ".format(r.db)) }
    if (vm.fftShowDiff) vm.diffs.forEach { (id, d) ->
        sb.append("#${id.label}−基准 " + (diffAt(d, rd.hz)?.let { "%.1f dB   ".format(it) } ?: "—（超出公共频段）   "))
    }
    return sb.toString()
}
