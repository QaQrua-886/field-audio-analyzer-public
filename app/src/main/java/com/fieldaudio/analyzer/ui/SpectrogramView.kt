package com.fieldaudio.analyzer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.dsp.SpecImage
import com.fieldaudio.analyzer.dsp.SpecSettings
import com.fieldaudio.analyzer.dsp.SpectrogramEngine
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** 对数频率轴的最低频率。 */
private const val LOG_MIN_HZ = 10.0
private const val FLOAT_BUFS = 4

/** 引擎渲染出的一段时间范围（逐列 dB）。 */
private class Img(val img: SpecImage, val start: Long, val end: Long, val engine: SpectrogramEngine, val buf: Int)

/** 映射到屏幕频率范围并着色后的位图。 */
private class Rendered(val bitmap: ImageBitmap, val src: Img, val range: AxisRange, val log: Boolean, val bmpBuf: Int)

/** 轮换的渲染缓冲（浮点图、像素、Bitmap），避免每次渲染分配几十 MB。 */
private class RenderBuffers {
    private val floats = arrayOfNulls<FloatArray>(FLOAT_BUFS)
    private val pixels = arrayOfNulls<IntArray>(2)
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    /** 正在着色的浮点缓冲，渲染时不能挑它。 */
    @Volatile var converting = -1

    fun floats(i: Int, size: Int): FloatArray =
        floats[i]?.takeIf { it.size >= size } ?: FloatArray(size).also { floats[i] = it }

    fun pixels(i: Int, size: Int): IntArray =
        pixels[i]?.takeIf { it.size >= size } ?: IntArray(size).also { pixels[i] = it }

    fun bitmap(i: Int, w: Int, h: Int): Bitmap =
        bitmaps[i]?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmaps[i]?.recycle(); bitmaps[i] = it }
}

/**
 * 时频图。与波形共用时间轴（同一个 TimeViewport），频率轴可单独缩放平移：
 * 单指拖动 = 时间 + 频率平移；双指横向张合 = 时间缩放，纵向张合 = 频率缩放（以手指处为中心）；
 * 左侧频率刻度上拖动 / 张合只动频率，双击复位；底部时间刻度同理。单击读数，长按拖动建选区。
 */
@Composable
fun SpectrogramView(
    slot: FileSlot,
    display: SpecDisplay,
    onDisplay: (SpecDisplay) -> Unit,
    settings: SpecSettings,
    onSettings: (SpecSettings) -> Unit,
    playFrame: Long?,
    onSelectionDone: (Selection?) -> Unit,
    modifier: Modifier = Modifier,
    onEditColors: () -> Unit = {},
    /** 不显示波形时在时频图上标出文件编号。 */
    badge: FileId? = null,
) {
    val vp = slot.viewport
    val engine = slot.spectrogram ?: return
    val progress by engine.progress.collectAsState()
    val progStep = (progress * 20).toInt()
    var canvas by remember { mutableStateOf(IntSize.Zero) }
    var img by remember(slot) { mutableStateOf<Img?>(null) }
    var rendered by remember(slot) { mutableStateOf<Rendered?>(null) }
    val buffers = remember(slot) { RenderBuffers() }
    val renderLock = remember(slot) { Mutex() }
    var tapped by remember(slot) { mutableStateOf<Pair<Long, Double>?>(null) }
    val drag = remember(slot) { SelectionDrag() }
    val shownSel = if (drag.active) drag.shown else slot.selection
    val nyq = slot.sampleRate / 2.0
    val log = display.logFreq
    val lim = AxisLimits(0.0, nyq, minSpan = 4.0, logFloor = LOG_MIN_HZ)
    fun rangeFor(lg: Boolean) = (slot.freqRange ?: AxisRange(0.0, nyq)).clamp(lg, lim)
    fun curRange() = rangeFor(log)
    val range = curRange()
    val displayState = rememberUpdatedState(display)
    val measurer = rememberTextMeasurer()
    val leftPx = with(LocalDensity.current) { PlotDims.Left.toPx() }

    val start = vp.startFrame
    val end = vp.endFrame
    LaunchedEffect(engine, start, end, canvas.width, progStep) {
        if (canvas.width <= 0) return@LaunchedEffect
        delay(50)
        val cols = canvas.width.coerceIn(1, 2048)
        val busy = setOf(img?.buf, rendered?.src?.buf, buffers.converting)
        val buf = (0 until FLOAT_BUFS).first { it !in busy }
        val reuse = buffers.floats(buf, cols * engine.rows)
        // 加锁 + runInSlot 被取消时会等旧任务停下，不会两个任务同时写一个缓冲
        val im = renderLock.withLock { slot.runInSlot { engine.render(start, end, cols, reuse) } }
        img = Img(im, start, end, engine, buf)
    }
    // 着色：按顺序处理最新的请求（conflate），频率缩放连续触发时不会饿死
    LaunchedEffect(slot) {
        snapshotFlow { val d = displayState.value; Triple(img, canvas.height, Pair(d, rangeFor(d.logFreq))) }
            .conflate()
            .collect { (im, height, dr) ->
                if (im == null || height <= 0) return@collect
                val (d, r) = dr
                val bbuf = 1 - (rendered?.bmpBuf ?: 1)
                buffers.converting = im.buf
                try {
                    val bmp = withContext(Dispatchers.Default) { toBitmap(im, height, r, d, buffers, bbuf, coroutineContext) }
                    rendered = Rendered(bmp, im, r, d.logFreq, bbuf)
                } finally { buffers.converting = -1 }
            }
    }

    val plotW = { canvas.width.toFloat() }
    val plotH = { canvas.height.toFloat() }
    val spec = timeGestureSpec(
        slot, drag, plotW,
        onTap = { pos ->
            val f = vp.xToFrame(pos.x, plotW())
            tapped = f to curRange().value(1.0 - pos.y / plotH(), log)
            slot.cursorFrame = f
            slot.selection?.let { if (f !in it.lo until it.hi) onSelectionDone(null) }
        },
        onSelectionDone = onSelectionDone,
        onPanY = { dy -> if (plotH() > 0) slot.freqRange = curRange().pan(dy / plotH().toDouble(), log, lim) },
        onZoomY = { f, y -> if (plotH() > 0) slot.freqRange = curRange().zoom(f.toDouble(), 1.0 - y / plotH(), log, lim) },
    )

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxSize()) {
                // 频率刻度：拖动平移、张合缩放、双击复位（只动频率）
                Canvas(Modifier.width(PlotDims.Left).fillMaxHeight().axisGestures(
                    vertical = true,
                    onPan = { d -> if (plotH() > 0) slot.freqRange = curRange().pan(d / plotH().toDouble(), log, lim) },
                    onZoom = { f, a -> if (plotH() > 0) slot.freqRange = curRange().zoom(f.toDouble(), 1.0 - a / plotH(), log, lim) },
                    onReset = { slot.freqRange = null },
                )) {
                    val h = size.height
                    val ticks = freqTicks(range, log, (h / 36.dp.toPx()).toInt().coerceAtLeast(2))
                    for (t in ticks) {
                        val y = ((1 - range.fraction(t, log)) * h).toFloat()
                        drawLine(Palette.GridStrong, Offset(size.width - 4.dp.toPx(), y), Offset(size.width, y), 1f)
                        labelRightAt(measurer, fmtHzTick(t), size.width - 6.dp.toPx(), y)
                    }
                    labelRightAt(measurer, "Hz", size.width - 6.dp.toPx(), 6.dp.toPx(), AxisLabelStyle.copy(color = Palette.A))
                }
                Canvas(Modifier.weight(1f).fillMaxHeight().background(Palette.PlotBg).onSizeChanged { canvas = it }.plotGestures(spec)) {
                    val w = size.width; val h = size.height
                    clipRect {
                        rendered?.takeIf { it.src.engine === engine }?.let { r ->
                            val x0 = vp.frameToX(r.src.start, w); val x1 = vp.frameToX(r.src.end, w)
                            // 频率范围变化后、新图出来前，把旧图按新范围拉伸显示（对数/线性在各自坐标里都是仿射的）
                            val same = r.log == log
                            val yTop = if (same) ((1 - range.fraction(r.range.hi, log)) * h).toFloat() else 0f
                            val yBot = if (same) ((1 - range.fraction(r.range.lo, log)) * h).toFloat() else h
                            if (x1 > x0 && yBot > yTop) drawImage(r.bitmap, dstOffset = IntOffset(x0.toInt(), yTop.toInt()),
                                dstSize = IntSize((x1 - x0).toInt().coerceAtLeast(1), (yBot - yTop).toInt().coerceAtLeast(1)))
                        }
                    }
                    for (t in freqTicks(range, log, (h / 36.dp.toPx()).toInt().coerceAtLeast(2))) {
                        hGrid(((1 - range.fraction(t, log)) * h).toFloat(), Color(0x18FFFFFF))
                    }
                    clipRect { drawHighlightBoxes(vp, slot.highlights, range, log) }
                    shownSel?.let { drawSelection(vp, it, fill = false) }
                    val cx = vp.frameToX(slot.cursorFrame, w)
                    if (cx in 0f..w) drawLine(Palette.Cursor, Offset(cx, 0f), Offset(cx, h), 1.5f)
                    playFrame?.let { p -> val px = vp.frameToX(p, w); if (px in 0f..w) drawLine(Palette.Play, Offset(px, 0f), Offset(px, h), 2f) }
                    tapped?.let { (f, hz) ->
                        val x = vp.frameToX(f, w); val y = ((1 - range.fraction(hz, log)) * h).toFloat()
                        drawCircle(Color.White, 7.dp.toPx() / 2, Offset(x, y), style = Stroke(1.5.dp.toPx()))
                        drawLine(Color(0x80FFFFFF), Offset(0f, y), Offset(w, y), 1f)
                    }
                }
                // 色标
                Canvas(Modifier.width(PlotDims.Right).fillMaxHeight()) {
                    val h = size.height
                    val bw = 6.dp.toPx(); val x0 = 4.dp.toPx()
                    val n = h.toInt().coerceAtLeast(1)
                    for (i in 0 until n) {
                        val t = 1f - i / (n - 1f).coerceAtLeast(1f)
                        drawRect(Color(display.colorMap.lut[(t * 255).toInt().coerceIn(0, 255)]), Offset(x0, i.toFloat()), Size(bw, 1.5f))
                    }
                    val style = AxisLabelStyle.copy(fontSize = 9.sp)
                    val right = size.width - 1.dp.toPx()
                    labelRightAt(measurer, "%.0f".format(display.topDb), right, 6.dp.toPx(), style)
                    labelRightAt(measurer, "%.0f".format(display.floorDb), right, h - 6.dp.toPx(), style)
                    labelRightAt(measurer, "dB", right, h / 2, style)
                }
            }
            // 左上角：设置摘要；进度
            Row(Modifier.align(Alignment.TopStart).padding(start = PlotDims.Left + 6.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                badge?.let { SlotBadge(it, Modifier.padding(end = 4.dp)) }
                Text("${settings.n} · ${settings.window.label}" + if (progress < 1f) "　计算中 ${(progress * 100).toInt()}%" else "",
                    color = Palette.TextDim, fontSize = 10.sp,
                    modifier = Modifier.background(Color(0x990B0F17), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            }
            ViewMenu(Modifier.align(Alignment.TopEnd).padding(end = PlotDims.Right)) {
                FreqPresets { hi -> slot.freqRange = hi?.let { AxisRange(if (log) LOG_MIN_HZ else 0.0, it) }; dismiss() }
                Divider()
                Header("频率轴")
                Choice("线性", !log) { onDisplay(display.copy(logFreq = false)) }
                Choice("对数", log) { onDisplay(display.copy(logFreq = true)) }
                Divider()
                FftLengthChoices(listOf(512, 1024, 2048, 4096, 8192), settings.n) { onSettings(settings.copy(n = it)) }
                WindowChoices(settings.window) { onSettings(settings.copy(window = it)) }
                Divider()
                Header("颜色（所有文件共用）")
                Choice("配色：${display.colorMap.name}…", false) { onEditColors() }
                Stepper("上限", "%.0f dB".format(display.topDb),
                    { if (display.topDb - 10 > display.floorDb) onDisplay(display.copy(topDb = display.topDb - 10)) },
                    { onDisplay(display.copy(topDb = (display.topDb + 10).coerceAtMost(20f))) })
                Stepper("下限", "%.0f dB".format(display.floorDb),
                    { onDisplay(display.copy(floorDb = (display.floorDb - 10).coerceAtLeast(-160f))) },
                    { if (display.floorDb + 10 < display.topDb) onDisplay(display.copy(floorDb = display.floorDb + 10)) })
            }
        }
        // 时间刻度：拖动平移、张合缩放、双击复位（只动时间）
        Canvas(Modifier.fillMaxWidth().height(PlotDims.Ruler).axisGestures(
            vertical = false,
            onPan = { d -> vp.pan(d, plotW()) },
            onZoom = { f, a -> vp.zoom(f, a - leftPx, plotW()) },
            onReset = { vp.reset() },
        )) { drawTimeRuler(measurer, vp, slot.sampleRate, PlotDims.Left.toPx(), plotW()) }
        ReadoutBar(specReadout(slot, tapped, rendered))
    }
}

private fun freqTicks(r: AxisRange, log: Boolean, target: Int): List<Double> =
    if (log) logTicks(r.lo, r.hi, target) else linearTicks(r.lo, r.hi, target)

private fun toBitmap(
    im: Img, height: Int, range: AxisRange, d: SpecDisplay, buffers: RenderBuffers, buf: Int, ctx: CoroutineContext,
): ImageBitmap {
    val img = im.img
    val engine = im.engine
    val rowOfY = IntArray(height) { y -> engine.hzToRow(range.value(1.0 - (y + 0.5) / height, d.logFreq)) }
    val px = buffers.pixels(buf, img.columns * height)
    for (y in 0 until height) {
        if (y and 31 == 0) ctx.ensureActive()
        val r = rowOfY[y]
        val o = y * img.columns
        for (c in 0 until img.columns) px[o + c] = d.colorMap.argb(img.db[c * img.rows + r], d.floorDb, d.topDb)
    }
    val bmp = buffers.bitmap(buf, img.columns, height)
    bmp.setPixels(px, 0, img.columns, 0, 0, img.columns, height)
    return bmp.asImageBitmap()
}

private fun specReadout(slot: FileSlot, tapped: Pair<Long, Double>?, r: Rendered?): String {
    val (f, hz) = tapped ?: return "单击读数 · 长按拖动选区 · 纵向双指缩放频率 · 拖左侧刻度平移频率"
    var dbText = "—"
    val im = r?.src
    if (im != null && f in im.start until im.end && im.end > im.start) {
        val c = ((f - im.start).toDouble() / (im.end - im.start) * im.img.columns).toInt().coerceIn(0, im.img.columns - 1)
        val v = im.img.db[c * im.img.rows + im.engine.hzToRow(hz)]
        if (!v.isNaN()) dbText = "%.1f dBFS".format(v)
    }
    return "T ${fmtTime(f, slot.sampleRate)}   F ${fmtHz(hz)}   $dbText"
}
