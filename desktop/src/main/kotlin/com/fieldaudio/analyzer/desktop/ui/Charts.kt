package com.fieldaudio.analyzer.desktop.ui

import com.fieldaudio.analyzer.ui.FftHolds
import com.fieldaudio.analyzer.ui.HoldSource
import com.fieldaudio.analyzer.ui.drawPairSpectra
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.DiffMap
import com.fieldaudio.analyzer.compare.Finding
import com.fieldaudio.analyzer.compare.Source
import com.fieldaudio.analyzer.compare.SpecPair
import com.fieldaudio.analyzer.compare.diffMapArgb
import com.fieldaudio.analyzer.compare.diffRowOfHz
import java.awt.image.BufferedImage
import kotlin.math.ln

private val ChartLabel = TextStyle(color = Pal.TextDim, fontSize = 11.sp)
private val ChartHeight = 220.dp

private fun DrawScope.label(m: TextMeasurer, s: String, x: Float, y: Float, alignRight: Boolean = false) {
    val r = m.measure(s, ChartLabel)
    drawText(r, topLeft = Offset(if (alignRight) x - r.size.width else x, y - r.size.height / 2f))
}

private fun fmtHzTick(f: Double) = if (f >= 1000) "${(f / 1000).toInt()}k" else "${f.toInt()}"
private fun fracLog(hz: Double, lo: Double, hi: Double) = ((ln(hz.coerceAtLeast(lo)) - ln(lo)) / (ln(hi) - ln(lo))).toFloat()

/** 差异图像素 → 图片（配色与手机共用 [diffMapArgb]）。 */
private fun diffImage(m: DiffMap): ImageBitmap {
    val img = BufferedImage(m.cols, m.rows, BufferedImage.TYPE_INT_ARGB)
    img.setRGB(0, 0, m.cols, m.rows, diffMapArgb(m, Pal.Cursor.toArgb(), Pal.A.toArgb(), Pal.PlotBg.toArgb()), 0, m.cols)
    return img.toComposeImageBitmap()
}

/** 时频差异图（NG − 参照）：频带按行均分（频带本身对数分布），时频发现画成虚线框，选中的实线。 */
@Composable
fun DiffMapChart(map: DiffMap, findings: List<Finding>, selected: Finding?, modifier: Modifier = Modifier) {
    val bmp = remember(map) { diffImage(map) }
    val measurer = rememberTextMeasurer()
    val loHz = map.edgesHz.first().coerceAtLeast(1.0); val hiHz = map.edgesHz.last()
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(ChartHeight)) {
            val left = 40.dp.toPx(); val bottom = 16.dp.toPx()
            val w = size.width - left; val h = size.height - bottom
            drawRect(Pal.PlotBg, Offset(left, 0f), Size(w, h))
            drawImage(bmp, dstOffset = IntOffset(left.toInt(), 0), dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.None)
            fun yOfHz(hz: Double): Float = (h - diffRowOfHz(map.edgesHz, hz) / map.rows * h).toFloat()
            fun xOf(t: Double) = (left + (t - map.startSec) / (map.endSec - map.startSec) * w).toFloat()
            for (f in listOf(100.0, 1000.0, 10000.0)) if (f in loHz..hiHz) {
                val y = yOfHz(f)
                drawLine(Pal.Grid, Offset(left, y), Offset(left + w, y), 1f)
                label(measurer, fmtHzTick(f), left - 4.dp.toPx(), y, alignRight = true)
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
        Row(Modifier.padding(start = 40.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(Pal.Cursor)); Text(" NG 高", color = Pal.TextDim, fontSize = 12.sp)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(9.dp).background(Pal.A)); Text(" NG 低", color = Pal.TextDim, fontSize = 12.sp)
            Text("（框 = 时频差异区域）", color = Pal.TextDim, fontSize = 12.sp)
        }
    }
}

/** 参照与 NG 的平均谱叠加（对数频率），可切换底噪段 / 有效信号段。 */
@Composable
fun SpectrumPairChart(bank: com.fieldaudio.analyzer.dsp.SpectrumHolds,
                      update: (com.fieldaudio.analyzer.dsp.SpectrumHolds) -> Unit, pairs: List<SpecPair>, refName: String, ngName: String, modifier: Modifier = Modifier) {
    if (pairs.isEmpty()) return
    var sel by remember(pairs) { mutableIntStateOf(0) }
    val p = pairs[sel.coerceIn(0, pairs.size - 1)]
    val measurer = rememberTextMeasurer()
    val refColor = Pal.B; val ngColor = Pal.A
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pairs.forEachIndexed { i, sp ->
                val on = i == sel
                Text(sp.label, color = if (on) Pal.Text else Pal.TextDim, fontSize = 12.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) Pal.PanelHi else Color.Transparent)
                        .clickable { sel = i }.padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
        FftHolds(bank, update, listOf(
            HoldSource("NG", ngName + " · " + p.label, p.ng),
            HoldSource("参照", refName + " · " + p.label, p.ref)
        ))
        Canvas(Modifier.fillMaxWidth().height(ChartHeight).padding(top = 4.dp)) {
            val left = 40.dp.toPx(); val bottom = 16.dp.toPx()
            val w = size.width - left; val h = size.height - bottom
            drawRect(Pal.PlotBg, Offset(left, 0f), Size(w, h))
            val loHz = 20.0
            val live = listOf(p.ref to refColor, p.ng to ngColor)
            val spectra = listOf(p.ref, p.ng) + bank.visible.map { it.spectrum }
            val hiHz = spectra.maxOf { it.binHz * it.db.lastIndex }
            if (hiHz <= loHz || w < 2f) return@Canvas
            val top = spectra.maxOf { it.db.max() } + 5f
            val floor = maxOf(top - 160f, spectra.minOf { it.db.min() } - 5f)
            fun y(v: Float) = ((top - v.coerceIn(floor, top)) / (top - floor) * h)
            var g = (Math.ceil(floor / 20.0) * 20).toFloat()
            while (g < top) { drawLine(Pal.Grid, Offset(left, y(g)), Offset(left + w, y(g)), 1f); label(measurer, "${g.toInt()}", left - 4.dp.toPx(), y(g), true); g += 20f }
            for (f in listOf(100.0, 1000.0, 10000.0)) if (f < hiHz) {
                val x = left + fracLog(f, loHz, hiHz) * w
                drawLine(Pal.Grid, Offset(x, 0f), Offset(x, h), 1f)
                label(measurer, fmtHzTick(f), x - 8.dp.toPx(), h + bottom / 2)
            }
            drawPairSpectra(bank, live, left, w, loHz, hiHz, ::y)
            label(measurer, "dB", 0f, 6.dp.toPx())
        }
        Row(Modifier.padding(start = 40.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 12.dp, height = 3.dp).background(refColor)); Text(" 参照 $refName", color = Pal.TextDim, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(width = 12.dp, height = 3.dp).background(ngColor)); Text(" NG $ngName", color = Pal.TextDim, fontSize = 12.sp, maxLines = 1)
        }
    }
}
