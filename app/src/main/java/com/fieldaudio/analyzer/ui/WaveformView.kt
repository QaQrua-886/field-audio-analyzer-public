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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.ui.theme.Palette

/**
 * 时域波形。双指横向缩放时间、纵向放大幅度；单指拖动；单击放光标（点在选区外时取消选区）；
 * 长按拖动建选区，选区两端把手可拖，拖到边缘自动滚动。左侧幅度刻度上张合缩放幅度，双击复位。
 * 右上角：缩放到选区、全部显示。
 */
@Composable
fun WaveformView(
    slot: FileSlot,
    id: FileId,
    playFrame: Long?,
    onSelectionDone: (Selection?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val vp = slot.viewport
    var ampZoom by rememberSaveable(slot) { mutableFloatStateOf(1f) }
    val drag = remember(slot) { SelectionDrag() }
    val shownSel = if (drag.active) drag.shown else slot.selection
    val waveColor = Palette.of(id)
    val measurer = rememberTextMeasurer()
    var canvasW by remember { mutableIntStateOf(0) }
    var data by remember(slot) { mutableStateOf<WaveData?>(null) }

    // 读文件、查金字塔都在后台做，主线程只画结果（10 分钟文件放大时一次可能读几 MB）
    val wf = slot.waveform
    val vStart = vp.startFrame
    val vVisible = vp.framesVisible
    LaunchedEffect(wf, slot.edited, slot.waveformVersion, slot.editVersion, vStart, vVisible, canvasW) {
        val w = canvasW
        if (w <= 0) return@LaunchedEffect
        val src = slot.edited
        // 在文件自己的 scope 里读：关闭文件时会等它结束再关句柄
        data = slot.runInSlot {
            if (vVisible <= w) {
                val n = (vVisible + 2).toInt()
                val pts = FloatArray(n)
                val got = src.read(vStart, n, pts)
                WaveData(vStart, 1.0, got, pts, pts, points = true)
            } else if (!wf.ready && vVisible > 256L * w) {
                null
            } else {
                val mn = FloatArray(w); val mx = FloatArray(w)
                wf.query(vStart, vStart + vVisible, w, mn, mx)
                WaveData(vStart, vVisible.toDouble() / w, w, mn, mx, points = false)
            }
        }
    }

    val plotW = { canvasW.toFloat() }
    val zoomAmp: (Float) -> Unit = { f -> ampZoom = (ampZoom * f).coerceIn(1f, 1000f) }
    val spec = timeGestureSpec(
        slot, drag, plotW,
        onTap = { pos ->
            val f = vp.xToFrame(pos.x, plotW())
            slot.cursorFrame = f
            slot.selection?.let { if (f !in it.lo until it.hi) onSelectionDone(null) }
        },
        onSelectionDone = onSelectionDone,
        onZoomY = { f, _ -> zoomAmp(f) },
    )

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxSize()) {
                // 幅度刻度：张合缩放幅度，双击复位
                Canvas(Modifier.width(PlotDims.Left).fillMaxHeight().axisGestures(
                    vertical = true, onPan = {}, onZoom = { f, _ -> zoomAmp(f) }, onReset = { ampZoom = 1f },
                )) {
                    val mid = size.height / 2
                    val yScale = mid * 0.92f * ampZoom
                    val full = 1f / ampZoom
                    val r = size.width - 6.dp.toPx()
                    labelRightAt(measurer, "0", r, mid)
                    labelRightAt(measurer, fmtAmp(full), r, mid - yScale * full)
                    labelRightAt(measurer, "-" + fmtAmp(full), r, mid + yScale * full)
                }
                Canvas(Modifier.weight(1f).fillMaxHeight().background(Palette.PlotBg)
                    .onSizeChanged { canvasW = it.width }.plotGestures(spec)) {
                    val w = size.width; val h = size.height
                    val mid = h / 2
                    val yScale = mid * 0.92f * ampZoom
                    fun y(v: Float) = (mid - v * yScale).coerceIn(0f, h)

                    // 网格：0、±满幅（放大后看不到满幅时画 ±可见上限）、时间刻度竖线
                    hGrid(mid, Palette.GridStrong)
                    hGrid(y(1f / ampZoom)); hGrid(y(-1f / ampZoom))
                    val s0 = vp.start / slot.sampleRate; val s1 = (vp.start + vp.visible) / slot.sampleRate
                    for (t in linearTicks(s0, s1, (w / 70.dp.toPx()).toInt().coerceAtLeast(2))) vGrid(((t - s0) / (s1 - s0) * w).toFloat())

                    drawHighlightBands(vp, slot.highlights)
                    shownSel?.let { drawSelection(vp, it, fill = true) }

                    // 数据由后台算好；按数据自身的帧位置画，拖动时旧数据跟着平移，新数据到了再替换
                    val visible = vp.framesVisible
                    when (val d = data) {
                        null -> drawText(measurer, "正在生成波形…", Offset(8f, 8f), style = AxisLabelStyle.copy(fontSize = 12.sp))
                        else -> if (d.points) {
                            val path = Path()
                            for (i in 0 until d.cols) {
                                val x = vp.frameToX(d.start + i, w); val yy = y(d.mx[i])
                                if (i == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
                            }
                            drawPath(path, waveColor, style = Stroke(1.5.dp.toPx()))
                            if (visible <= w / 8) for (i in 0 until d.cols) drawCircle(waveColor, 2.5.dp.toPx(), Offset(vp.frameToX(d.start + i, w), y(d.mx[i])))
                        } else {
                            val colW = (d.span / visible * w).toFloat()
                            for (c in 0 until d.cols) {
                                val x = vp.frameToX(d.start + (c * d.span).toLong(), w) + colW / 2
                                if (x < -colW || x > w + colW) continue
                                val top = y(d.mx[c]); val bot = y(d.mn[c])
                                drawLine(waveColor, Offset(x, top), Offset(x, maxOf(bot, top + 1f)), maxOf(1f, colW))
                            }
                        }
                    }

                    val cx = vp.frameToX(slot.cursorFrame, w)
                    if (cx in 0f..w) drawLine(Palette.Cursor, Offset(cx, 0f), Offset(cx, h), 1.5f)
                    playFrame?.let { p ->
                        val px = vp.frameToX(p, w)
                        if (px in 0f..w) drawLine(Palette.Play, Offset(px, 0f), Offset(px, h), 2f)
                    }
                }
                Spacer(Modifier.width(PlotDims.Right).fillMaxHeight())
            }
            // 左上角：文件标签 + 幅度倍数
            Row(Modifier.align(Alignment.TopStart).padding(start = PlotDims.Left + 6.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SlotBadge(id)
                if (ampZoom > 1.01f) Text("  ×%.1f".format(ampZoom), color = Palette.TextDim, fontSize = 10.sp)
            }
            Row(Modifier.align(Alignment.TopEnd).padding(end = PlotDims.Right)) {
                slot.selection?.takeIf { it.hi > it.lo }?.let { s ->
                    OverlayIconButton(AppIcons.ZoomSel, "缩放到选区", { vp.show(s.lo, s.hi) })
                }
                OverlayIconButton(AppIcons.Fit, "全部显示", { vp.reset(); ampZoom = 1f; slot.freqRange = null })
            }
        }
        ReadoutBar(waveReadout(slot, shownSel))
    }
}

private fun fmtAmp(v: Float) = when {
    v >= 0.995f -> "1"
    v >= 0.1f -> "%.2f".format(v)
    v >= 0.001f -> "%.3f".format(v)
    else -> "%.1e".format(v)
}

/** 文件标签：彩色小方块 + A/B。 */
@Composable
fun SlotBadge(id: FileId, modifier: Modifier = Modifier) {
    Box(modifier.background(Palette.of(id).copy(alpha = 0.18f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) {
        Text(id.label, color = Palette.of(id), fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

private fun waveReadout(slot: FileSlot, sel: Selection?): String {
    val one = FloatArray(1)
    val v = runCatching { if (slot.edited.read(slot.cursorFrame, 1, one) == 1) one[0] else 0f }.getOrDefault(0f)
    val sb = StringBuilder("光标 ${fmtTime(slot.cursorFrame, slot.sampleRate)}   %+.5f  ${fmtDbfs(v)}".format(v))
    sel?.takeIf { it.hi > it.lo }?.let {
        sb.append("\n选区 ${fmtTime(it.lo, slot.sampleRate)} – ${fmtTime(it.hi, slot.sampleRate)}   Δ ${fmtTime(it.hi - it.lo, slot.sampleRate)}")
    }
    return sb.toString()
}

/** 后台算好的波形数据。points=true 时 mx 为逐点样本；否则每列跨 span 帧的 min/max。 */
private class WaveData(val start: Long, val span: Double, val cols: Int, val mn: FloatArray, val mx: FloatArray, val points: Boolean)

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp))
    }
}
