package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlin.math.abs

/** 色表选择 + 渐变编辑器。编辑时实时作用于时频图；取消则恢复打开前的色表。 */
@Composable
fun ColorMapDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val original = remember { vm.specDisplay.colorMap }
    var editing by remember { mutableStateOf<ColorMap?>(null) }
    val cancel = { vm.setColorMap(original); onDismiss() }
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(0.94f).clip(RoundedCornerShape(14.dp)).background(Palette.PanelHi)
            .padding(16.dp).verticalScroll(rememberScrollState())) {
            Text(if (editing == null) "时频图配色" else "编辑配色", color = Palette.Text, fontSize = 18.sp)
            Spacer(Modifier.height(10.dp))
            val e = editing
            if (e == null) {
                val cur = vm.specDisplay.colorMap
                (ColorMaps.presets + vm.customMaps).forEach { m ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (m == cur) Palette.Panel else Color.Transparent)
                        .clickable { vm.setColorMap(m) }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        GradientStrip(m, Modifier.width(120.dp).height(18.dp))
                        Text(m.name + if (m.builtIn) "" else "（自定义）", color = Palette.Text, fontSize = 14.sp,
                            modifier = Modifier.weight(1f).padding(start = 10.dp))
                        if (!m.builtIn) IconButton(onClick = { vm.deleteCustomMap(m.name) }, modifier = Modifier.size(40.dp)) {
                            Icon(AppIcons.Close, "删除 ${m.name}", Modifier.size(18.dp), tint = Palette.TextDim)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { editing = vm.specDisplay.colorMap }) { Text("编辑当前配色") }
                    TextButton(onClick = cancel) { Text("取消") }
                    TextButton(onClick = { vm.setColorMap(vm.specDisplay.colorMap); onDismiss() }) { Text("完成") }
                }
            } else {
                GradientEditor(e) { editing = it; vm.setColorMap(it, persist = false) }
                var name by remember { mutableStateOf(if (e.builtIn) "${e.name} 自定义" else e.name) }
                OutlinedTextField(name, { name = it.take(20) }, label = { Text("名称") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = cancel) { Text("取消") }
                    TextButton(onClick = { editing = null }) { Text("返回列表") }
                    TextButton(enabled = name.isNotBlank(), onClick = {
                        vm.saveCustomMap((editing ?: e).copy(name = name.trim())); onDismiss()
                    }) { Text("另存为并使用") }
                }
            }
        }
    }
}

@Composable
private fun GradientStrip(m: ColorMap, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(3.dp))) {
        val n = size.width.toInt().coerceAtLeast(1)
        for (x in 0 until n) drawRect(Color(m.lut[x * 255 / maxOf(1, n - 1)]), Offset(x.toFloat(), 0f), Size(1.5f, size.height))
    }
}

private val SWATCHES = longArrayOf(
    0xFF000000, 0xFFFFFFFF, 0xFF808080, 0xFF0A0A50, 0xFF0000FF, 0xFF00FFFF, 0xFF00FF00, 0xFF6A1B8A,
    0xFFD0306A, 0xFFFF0000, 0xFFFF8C1A, 0xFFFFE040, 0xFFFFFF00, 0xFFB00000, 0xFF440154, 0xFF21908D,
)

/**
 * 渐变编辑器：色带下方是色标把手。点空白处加点，拖动把手移动，长按把手删除，点把手选中后在下面改颜色。
 */
@Composable
private fun GradientEditor(m: ColorMap, onChange: (ColorMap) -> Unit) {
    var sel by remember { mutableIntStateOf(0) }
    val cur = rememberUpdatedState(m)
    val change = rememberUpdatedState(onChange)
    val touch = 24.dp
    Column {
        GradientStrip(m, Modifier.fillMaxWidth().height(48.dp).border(1.dp, Palette.Border, RoundedCornerShape(3.dp)))
        Canvas(Modifier.fillMaxWidth().height(40.dp)
            .pointerInput(Unit) {
                fun nearest(x: Float): Int? {
                    val w = size.width.toFloat()
                    return cur.value.stops.indices.minByOrNull { abs(cur.value.stops[it].pos * w - x) }
                        ?.takeIf { abs(cur.value.stops[it].pos * w - x) <= touch.toPx() }
                }
                detectTapGestures(
                    onTap = { p ->
                        val i = nearest(p.x)
                        if (i != null) sel = i else {
                            val pos = (p.x / size.width).coerceIn(0f, 1f)
                            val next = cur.value.withStop(ColorStop(pos, cur.value.lut[(pos * 255).toInt()]))
                            if (next !== cur.value) { change.value(next); sel = next.stops.size - 1 }
                        }
                    },
                    onLongPress = { p ->
                        nearest(p.x)?.let { i -> val next = cur.value.withoutStop(i); if (next !== cur.value) { change.value(next); sel = 0 } }
                    },
                )
            }
            .pointerInput(Unit) {
                var dragging: Int? = null
                detectDragGestures(
                    onDragStart = { p ->
                        val w = size.width.toFloat()
                        dragging = cur.value.stops.indices.minByOrNull { abs(cur.value.stops[it].pos * w - p.x) }
                        dragging?.let { sel = it }
                    },
                    onDragEnd = { dragging = null },
                    onDrag = { ch, _ -> dragging?.let { i -> change.value(cur.value.moveStop(i, ch.position.x / size.width)) } },
                )
            }) {
            m.stops.forEachIndexed { i, s ->
                val x = s.pos * size.width
                val path = Path().apply { moveTo(x, 2f); lineTo(x - 10.dp.toPx(), 20.dp.toPx()); lineTo(x + 10.dp.toPx(), 20.dp.toPx()); close() }
                drawPath(path, Color(s.argb))
                drawPath(path, if (i == sel) Palette.Cursor else Palette.Text, style = Stroke(if (i == sel) 2.5f else 1f))
            }
        }
        Text("点空白处加色标点（最多 $MAX_STOPS 个），拖动移动，长按删除", color = Palette.TextDim, fontSize = 11.sp)
        val stop = m.stops.getOrNull(sel) ?: return@Column
        ColorPicker(stop.argb) { change.value(cur.value.recolor(sel, it)) }
    }
}

@Composable
private fun ColorPicker(argb: Int, onPick: (Int) -> Unit) {
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(argb, it) }
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SWATCHES.take(8).forEach { c -> Swatch(c.toInt(), Modifier.weight(1f)) { onPick(c.toInt()) } }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SWATCHES.drop(8).forEach { c -> Swatch(c.toInt(), Modifier.weight(1f)) { onPick(c.toInt()) } }
        }
        listOf("色相" to 360f, "饱和度" to 1f, "亮度" to 1f).forEachIndexed { k, (label, max) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.width(48.dp))
                Slider(hsv[k], { v -> val h = hsv.copyOf(); h[k] = v; onPick(android.graphics.Color.HSVToColor(h)) },
                    valueRange = 0f..max, modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = Color(argb), activeTrackColor = Palette.A))
            }
        }
        var hex by remember(argb) { mutableStateOf("%06X".format(argb and 0xFFFFFF)) }
        OutlinedTextField(hex, { t ->
            hex = t.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
            if (hex.length == 6) onPick((0xFF shl 24) or hex.toInt(16))
        }, label = { Text("十六进制 RRGGBB") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Swatch(argb: Int, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(40.dp).clip(RoundedCornerShape(6.dp)).background(Color(argb))
        .border(1.dp, Palette.Border, RoundedCornerShape(6.dp)).clickable(onClick = onClick))
}
