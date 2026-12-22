package com.fieldaudio.analyzer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlin.math.abs

/** 拖动中的选区（只更新显示，松手才提交）。 */
class SelectionDrag {
    var shown by mutableStateOf<Selection?>(null)
        internal set
    var active by mutableStateOf(false)
        internal set
    internal var anchor = 0L
}

/**
 * 时间轴视图（波形、时频图）共用手势：单指拖动平移时间（[onPanY] 非空时同时平移纵轴）；
 * 双指横向张合缩放时间、纵向张合调用 [onZoomY]；单击 [onTap]；长按拖动建选区；
 * 按住选区两端的把手拖动调整该端；拖到边缘时视图自动滚动。
 */
@Composable
fun timeGestureSpec(
    slot: FileSlot,
    drag: SelectionDrag,
    width: () -> Float,
    onTap: (Offset) -> Unit,
    onSelectionDone: (Selection?) -> Unit,
    onPanY: ((dy: Float) -> Unit)? = null,
    onZoomY: ((factor: Float, anchorY: Float) -> Unit)? = null,
): PlotGestureSpec {
    val vp = slot.viewport
    val handlePx = with(LocalDensity.current) { 28.dp.toPx() }
    // 每次重组新建（很便宜）；plotGestures 每次按下时取最新的一份
    return PlotGestureSpec(
        onTap = onTap,
        onPan = { dx, dy -> vp.pan(dx, width()); onPanY?.invoke(dy) },
        onZoom = { fx, fy, c -> if (fx != 1f) vp.zoom(fx, c.x, width()); if (fy != 1f) onZoomY?.invoke(fy, c.y) },
        grab = grab@{ pos ->
            val s = slot.selection ?: return@grab false
            val w = width()
            val dl = abs(pos.x - vp.frameToX(s.lo, w)); val dh = abs(pos.x - vp.frameToX(s.hi, w))
            if (minOf(dl, dh) > handlePx) return@grab false
            drag.anchor = if (dl <= dh) s.hi else s.lo
            drag.shown = s; drag.active = true
            true
        },
        longPress = { pos ->
            drag.anchor = vp.xToFrame(pos.x, width())
            drag.shown = Selection(drag.anchor, drag.anchor); drag.active = true
        },
        drag = { pos -> drag.shown = Selection(drag.anchor, vp.xToFrame(pos.x, width())) },
        dragEnd = {
            val s = drag.shown
            drag.active = false; drag.shown = null
            onSelectionDone(s?.takeIf { it.hi > it.lo })
        },
    )
}

/** 画选区：半透明填充 + 两端竖线 + 顶部可抓的把手。 */
fun DrawScope.drawSelection(vp: TimeViewport, s: Selection, fill: Boolean) {
    val w = size.width; val h = size.height
    val a = vp.frameToX(s.lo, w); val b = vp.frameToX(s.hi, w)
    val x0 = a.coerceIn(0f, w); val x1 = b.coerceIn(0f, w)
    if (fill && x1 > x0) drawRect(Palette.Selection.copy(alpha = 0.16f), Offset(x0, 0f), Size(x1 - x0, h))
    val lw = 1.5.dp.toPx(); val hw = 10.dp.toPx(); val hh = 18.dp.toPx()
    for (x in listOf(a, b)) {
        if (x < -hw || x > w + hw) continue
        drawRect(Palette.Selection, Offset(x - lw / 2, 0f), Size(lw, h))
        drawRoundRect(Palette.Selection, Offset(x - hw / 2, 0f), Size(hw, hh), CornerRadius(3.dp.toPx()))
    }
}
