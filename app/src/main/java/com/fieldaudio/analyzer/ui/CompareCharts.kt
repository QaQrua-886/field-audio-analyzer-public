package com.fieldaudio.analyzer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.DiffMap
import com.fieldaudio.analyzer.compare.diffMapArgb
import com.fieldaudio.analyzer.compare.diffRowOfHz
import com.fieldaudio.analyzer.compare.DIFF_SHOW_DB
import com.fieldaudio.analyzer.compare.DIFF_FULL_DB
import com.fieldaudio.analyzer.compare.Finding
import com.fieldaudio.analyzer.compare.SpecPair
import com.fieldaudio.analyzer.compare.Source
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.ln


private val ChartLabel = TextStyle(color = Palette.TextDim, fontSize = 10.sp)

private fun DrawScope.label(m: TextMeasurer, s: String, x: Float, y: Float, alignRight: Boolean = false) {
    val r = m.measure(s, ChartLabel)
    drawText(r, topLeft = Offset(if (alignRight) x - r.size.width else x, y - r.size.height / 2f))
}

private fun fracLog(hz: Double, lo: Double, hi: Double) = ((ln(hz.coerceAtLeast(lo)) - ln(lo)) / (ln(hi) - ln(lo))).toFloat()

/** 差异图位图：每格一个像素（列 = x，行 = y，高频在上），红 = NG 高、青 = NG 低。 */
private fun diffBitmap(m: DiffMap): Bitmap =
    Bitmap.createBitmap(diffMapArgb(m, Palette.Cursor.toArgb(), Palette.A.toArgb(), Palette.PlotBg.toArgb()), m.cols, m.rows, Bitmap.Config.ARGB_8888)

/**
 * 时频差异图（NG − 基准）。频率轴按频带均分（频带本身是对数分布），时间是参照时间；
 * 时频发现画成虚线框，选中的实线。
 */
@Composable
fun DiffMapChart(map: DiffMap, findings: List<Finding>, selected: Finding?, modifier: Modifier = Modifier) {
    val bmp = remember(map) { diffBitmap(map).asImageBitmap() }
    val measurer = rememberTextMeasurer()
    val loHz = map.edgesHz.first().coerceAtLeast(1.0); val hiHz = map.edgesHz.last()
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(150.dp)) {
            val left = 34.dp.toPx(); val bottom = 14.dp.toPx()
            val w = size.width - left; val h = size.height - bottom
            drawRect(Palette.PlotBg, Offset(left, 0f), Size(w, h))
            drawImage(bmp, dstOffset = IntOffset(left.toInt(), 0), dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.None)
            // 行号 → y：频带边界按行均分
            fun yOfHz(hz: Double): Float = (h - diffRowOfHz(map.edgesHz, hz) / map.rows * h).toFloat()
            fun xOf(t: Double) = (left + (t - map.startSec) / (map.endSec - map.startSec) * w).toFloat()
            for (f in listOf(100.0, 1000.0, 10000.0)) if (f in loHz..hiHz) {
                val y = yOfHz(f)
                drawLine(Color(0x22FFFFFF), Offset(left, y), Offset(left + w, y), 1f)
                label(measurer, fmtHzTick(f), left - 3.dp.toPx(), y, alignRight = true)
            }
            label(measurer, String.format(java.util.Locale.US, "%.1f s", map.startSec), left, h + bottom / 2)
            label(measurer, String.format(java.util.Locale.US, "%.1f s", map.endSec), left + w, h + bottom / 2, alignRight = true)
            val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))
            for (fd in findings.sortedBy { it === selected }) {
                if (fd.source != Source.TF) continue
                val t = fd.refTime ?: continue; val fr = fd.freq ?: continue
                val x0 = xOf(t.startSec); val x1 = maxOf(x0 + 2f, xOf(t.endSec))
                val y0 = yOfHz(fr.second); val y1 = maxOf(y0 + 2f, yOfHz(fr.first))
                val sel = fd === selected
                drawRect(if (sel) Color.White else Color(0x99FFFFFF), Offset(x0, y0), Size(x1 - x0, y1 - y0),
                    style = if (sel) Stroke(2.dp.toPx()) else Stroke(1.dp.toPx(), pathEffect = dash))
            }
        }
        Row(Modifier.padding(start = 34.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(Palette.Cursor)); Text(" NG 高", color = Palette.TextDim, fontSize = 11.sp)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(8.dp).background(Palette.A)); Text(" NG 低", color = Palette.TextDim, fontSize = 11.sp)
            Text("（框 = 时频差异区域）", color = Palette.TextDim, fontSize = 11.sp)
        }
    }
}

/** 基准与 NG 的平均谱叠加（对数频率），可切换底噪段 / 有效信号段。 */
@Composable
fun SpectrumPairChart(bank: com.fieldaudio.analyzer.dsp.SpectrumHolds,
                      update: (com.fieldaudio.analyzer.dsp.SpectrumHolds) -> Unit, pairs: List<SpecPair>, refColor: Color, ngColor: Color, refName: String, ngName: String, modifier: Modifier = Modifier) {
    if (pairs.isEmpty()) return
    var sel by remember(pairs) { mutableIntStateOf(0) }
    val p = pairs[sel.coerceIn(0, pairs.size - 1)]
    val measurer = rememberTextMeasurer()
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pairs.forEachIndexed { i, sp ->
                val on = i == sel
                Text(sp.label, color = if (on) Palette.Text else Palette.TextDim, fontSize = 12.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) Palette.PanelHi else Color.Transparent)
                        .clickable { sel = i }.padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
        FftHolds(bank, update, listOf(
            HoldSource("NG", ngName + " · " + p.label, p.ng),
            HoldSource("参照", refName + " · " + p.label, p.ref)
        ))
        Canvas(Modifier.fillMaxWidth().height(150.dp).padding(top = 4.dp)) {
            val left = 34.dp.toPx(); val bottom = 14.dp.toPx()
            val w = size.width - left; val h = size.height - bottom
            drawRect(Palette.PlotBg, Offset(left, 0f), Size(w, h))
            val loHz = 20.0
            val live = listOf(p.ref to refColor, p.ng to ngColor)
            val spectra = listOf(p.ref, p.ng) + bank.visible.map { it.spectrum }
            val hiHz = spectra.maxOf { it.binHz * it.db.lastIndex }
            if (hiHz <= loHz || w < 2f) return@Canvas
            val top = spectra.maxOf { it.db.max() } + 5f
            val floor = maxOf(top - 160f, spectra.minOf { it.db.min() } - 5f)
            fun y(v: Float) = ((top - v.coerceIn(floor, top)) / (top - floor) * h)
            var g = (Math.ceil(floor / 20.0) * 20).toFloat()
            while (g < top) { drawLine(Color(0x22FFFFFF), Offset(left, y(g)), Offset(left + w, y(g)), 1f); label(measurer, "${g.toInt()}", left - 3.dp.toPx(), y(g), true); g += 20f }
            for (f in listOf(100.0, 1000.0, 10000.0)) if (f < hiHz) {
                val x = left + fracLog(f, loHz, hiHz) * w
                drawLine(Color(0x22FFFFFF), Offset(x, 0f), Offset(x, h), 1f)
                label(measurer, fmtHzTick(f), x - 8.dp.toPx(), h + bottom / 2)
            }
            drawPairSpectra(bank, live, left, w, loHz, hiHz, ::y)
            label(measurer, "dB", 0f, 6.dp.toPx())
        }
        Row(Modifier.padding(start = 34.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 12.dp, height = 3.dp).background(refColor)); Text(" 基准 $refName", color = Palette.TextDim, fontSize = 11.sp, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(width = 12.dp, height = 3.dp).background(ngColor)); Text(" NG $ngName", color = Palette.TextDim, fontSize = 11.sp, maxLines = 1)
        }
    }
}
