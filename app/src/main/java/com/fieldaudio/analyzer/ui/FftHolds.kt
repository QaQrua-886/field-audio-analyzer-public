package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.SpectrumHolds
import com.fieldaudio.analyzer.dsp.interp
import kotlin.math.ceil
import kotlin.math.ln

data class HoldSource(val button: String, val name: String, val spec: AvgSpectrum)

/** 两端共用。管理按钮固定，右侧可横滑查看任意数量的来源和保持曲线。 */
@Composable
fun FftHolds(bank: SpectrumHolds, update: (SpectrumHolds) -> Unit, sources: List<HoldSource>, hz: Double? = null) {
    var manage by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    val muted = Color(PaletteArgb.TextDim)
    val accent = Color(PaletteArgb.A)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("保持 " + bank.entries.size + "/32", color = if (bank.free == 0) Color(PaletteArgb.B) else accent,
            fontSize = 12.sp, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(8.dp))
                .background(accent.copy(alpha = 0.1f)).clickable { manage = true }.padding(9.dp, 12.dp))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (bank.free > 0) {
                for (src in sources) {
                    Text("＋" + src.button, color = Color(PaletteArgb.Text), fontSize = 12.sp,
                        modifier = Modifier.clickable { update(bank.add(src.name, src.spec)) }.padding(9.dp, 12.dp))
                }
                if (sources.size > 1 && sources.size <= bank.free) {
                    Text("＋全部", color = accent, fontSize = 12.sp,
                        modifier = Modifier.clickable { update(sources.fold(bank) { b, src -> b.add(src.name, src.spec) }) }.padding(9.dp, 12.dp))
                }
            }
            for (line in bank.entries) {
                val s = line.spectrum
                val value = if (line.shown && hz != null && hz in 0.0..s.binHz * s.db.lastIndex)
                    " %.1f dB".format(interp(s, hz)) else ""
                Text("H" + line.id + value, color = if (line.shown) Color(line.argb) else muted.copy(alpha = 0.6f),
                    fontSize = 12.sp, modifier = Modifier.clickable { update(bank.toggle(line.id)) }.padding(8.dp, 12.dp))
            }
        }
    }
    if (manage) AlertDialog(
        onDismissRequest = { manage = false; clear = false },
        title = { Text("FFT 保持曲线 · " + bank.entries.size + "/32", fontSize = 18.sp) },
        text = {
            Column {
                Text("点 ＋ 保存当前频谱。点 H 编号可显示或隐藏，关闭源文件后仍保留，退出应用后清除。", fontSize = 12.sp)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(bank.entries, key = { it.id }) { line ->
                        Row(Modifier.fillMaxWidth().clickable { update(bank.toggle(line.id)) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(line.shown, { update(bank.toggle(line.id)) })
                            Column(Modifier.weight(1f)) {
                                Text("H" + line.id + " · " + line.label, color = Color(line.argb),
                                    fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val s = line.spectrum
                                Text(s.n.toString() + " 点 · " + s.window.label + " · " + s.frames + " 帧",
                                    color = muted, fontSize = 11.sp)
                            }
                            TextButton(onClick = { update(bank.remove(line.id)); clear = false }) { Text("移除") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { manage = false; clear = false }) { Text("完成") } },
        dismissButton = {
            if (bank.entries.isNotEmpty()) TextButton(onClick = {
                if (clear) { update(SpectrumHolds()); manage = false; clear = false } else clear = true
            }) { Text(if (clear) "确认清空" else "全部清空", color = Color(PaletteArgb.Cursor)) }
        }
    )
}

/** 对比图按真实频率重映射快照。超过源文件奈奎斯特频率的部分不延伸。 */
fun DrawScope.drawPairSpectra(bank: SpectrumHolds, live: List<Pair<AvgSpectrum, Color>>,
                              left: Float, width: Float, lo: Double, hi: Double, y: (Float) -> Float) {
    val ratio = ln(hi / lo)
    val edges = DoubleArray(width.toInt() + 1) { lo * kotlin.math.exp(ratio * it / width) }
    fun plot(s: AvgSpectrum, color: Color, stroke: Float) {
        val path = Path()
        for (x in 0 until edges.lastIndex) {
            val hz = edges[x]
            if (hz > s.binHz * s.db.lastIndex) break
            val a = ceil(hz / s.binHz).toInt()
            val b = minOf((edges[x + 1] / s.binHz).toInt(), s.db.lastIndex)
            var v = if (a > b) interp(s, hz) else s.db[a]
            for (i in a + 1..b) v = maxOf(v, s.db[i])
            if (x == 0) path.moveTo(left, y(v)) else path.lineTo(left + x, y(v))
        }
        drawPath(path, color, style = Stroke(stroke))
    }
    for (line in bank.visible) plot(line.spectrum, Color(line.argb), 1.dp.toPx())
    for ((s, color) in live) plot(s, color, 1.3.dp.toPx())
}
