package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ln

/**
 * 绘图区手势的回调。所有坐标是绘图区内的像素。
 * - [onPan]：单指拖动（双指时为中心点移动），dx/dy 为手指位移，内容跟着手指走
 * - [onZoom]：双指张合；方向在手势开始时锁定（横 / 纵 / 两向），避免横向缩放时纵轴跟着抖
 * - [grab]：按下即抓住某物（如选区端点）时返回 true，之后的移动交给 [drag]
 * - [longPress]：长按开始拖动操作（选区、光标），之后同样交给 [drag]
 * - 拖动操作中手指停在左右边缘附近时自动调用 [onPan] 滚动视图并再次 [drag]，
 *   所以选区可以一直拉到屏幕外，不必把手指放到屏幕边缘（那里常被系统返回手势吃掉）。
 */
class PlotGestureSpec(
    val onTap: (Offset) -> Unit = {},
    val onPan: (dx: Float, dy: Float) -> Unit = { _, _ -> },
    val onZoom: (fx: Float, fy: Float, centroid: Offset) -> Unit = { _, _, _ -> },
    val grab: ((Offset) -> Boolean)? = null,
    val longPress: ((Offset) -> Unit)? = null,
    val drag: (Offset) -> Unit = {},
    val dragEnd: () -> Unit = {},
)

private enum class Mode { TAP, PAN, LONG, TRANSFORM }

@Composable
fun Modifier.plotGestures(spec: PlotGestureSpec): Modifier {
    val cur by rememberUpdatedState(spec)
    val haptic = LocalHapticFeedback.current
    // 请求系统不要在绘图区上触发边缘返回手势（系统每条边最多让出 200dp 高）
    return systemGestureExclusion().pointerInput(Unit) {
        val edge = 40.dp.toPx()
        val maxSpeed = 12.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val s = cur
            if (s.grab?.invoke(down.position) == true) {
                down.consume()
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                dragLoop(down.id, down.position, s, edge, maxSpeed)
                return@awaitEachGesture
            }
            val slop = viewConfiguration.touchSlop
            val detect: suspend AwaitPointerEventScope.() -> Mode = {
                var m: Mode? = null
                while (m == null) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull { it.id == down.id }
                    m = when {
                        e.changes.count { it.pressed } >= 2 -> Mode.TRANSFORM
                        c == null || !c.pressed -> Mode.TAP
                        (c.position - down.position).getDistance() > slop -> Mode.PAN
                        else -> null
                    }
                }
                m
            }
            val mode = if (s.longPress != null) withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { detect() } ?: Mode.LONG
                else detect()
            when (mode) {
                Mode.TAP -> s.onTap(down.position)
                Mode.LONG -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    s.longPress?.invoke(down.position)
                    dragLoop(down.id, down.position, s, edge, maxSpeed)
                }
                Mode.PAN, Mode.TRANSFORM -> panAndZoom(s)
            }
        }
    }
}

/** 拖动操作（选区 / 端点 / 光标），带边缘自动滚动。 */
private suspend fun AwaitPointerEventScope.dragLoop(id: PointerId, start: Offset, s: PlotGestureSpec, edge: Float, maxSpeed: Float) {
    var pos = start
    while (true) {
        val e = withTimeoutOrNull(16) { awaitPointerEvent() }
        if (e != null) {
            val c = e.changes.firstOrNull { it.id == id } ?: break
            if (!c.pressed) break
            pos = c.position
            c.consume()
        }
        val w = size.width.toFloat()
        val v = when {
            pos.x < edge -> -maxSpeed * ((edge - pos.x) / edge).coerceIn(0f, 1.5f)
            pos.x > w - edge -> maxSpeed * ((pos.x - (w - edge)) / edge).coerceIn(0f, 1.5f)
            else -> 0f
        }
        if (v != 0f) s.onPan(-v, 0f)
        if (e != null || v != 0f) s.drag(Offset(pos.x.coerceIn(0f, w), pos.y))
    }
    s.dragEnd()
}

/** 单指平移；双指缩放（方向锁定）+ 平移；直到所有手指抬起。 */
private suspend fun AwaitPointerEventScope.panAndZoom(s: PlotGestureSpec) {
    var lock = 0 // 0 未定，1 横向，2 纵向，3 两向
    var accX = 1f; var accY = 1f
    while (true) {
        val e = awaitPointerEvent()
        val pressed: List<PointerInputChange> = e.changes.filter { it.pressed }
        if (pressed.isEmpty()) break
        if (pressed.size >= 2) {
            val a = pressed[0]; val b = pressed[1]
            val prevDx = abs(a.previousPosition.x - b.previousPosition.x)
            val curDx = abs(a.position.x - b.position.x)
            val prevDy = abs(a.previousPosition.y - b.previousPosition.y)
            val curDy = abs(a.position.y - b.position.y)
            val prevC = (a.previousPosition + b.previousPosition) / 2f
            val curC = (a.position + b.position) / 2f
            val fx = if (prevDx > 30f && curDx > 30f) curDx / prevDx else 1f
            val fy = if (prevDy > 30f && curDy > 30f) curDy / prevDy else 1f
            if (lock == 0) {
                accX *= fx; accY *= fy
                val lx = abs(ln(accX)); val ly = abs(ln(accY))
                if (maxOf(lx, ly) > 0.06f) {
                    lock = when { lx > 2.5f * ly -> 1; ly > 2.5f * lx -> 2; else -> 3 }
                    s.onZoom(if (lock and 1 != 0) accX else 1f, if (lock and 2 != 0) accY else 1f, curC)
                }
            } else {
                s.onZoom(if (lock and 1 != 0) fx else 1f, if (lock and 2 != 0) fy else 1f, curC)
            }
            s.onPan(curC.x - prevC.x, curC.y - prevC.y)
        } else {
            val c = pressed[0]
            s.onPan(c.position.x - c.previousPosition.x, c.position.y - c.previousPosition.y)
        }
        e.changes.forEach { it.consume() }
    }
}

/**
 * 坐标轴（刻度条）上的手势：沿轴单指拖动 = 只平移该轴；双指张合 = 只缩放该轴；双击 = 该轴复位。
 * [vertical] 为 true 时取 y 方向。回调参数都是沿轴方向的像素。
 */
@Composable
fun Modifier.axisGestures(
    vertical: Boolean,
    onPan: (delta: Float) -> Unit,
    onZoom: (factor: Float, anchor: Float) -> Unit,
    onReset: () -> Unit,
): Modifier {
    val pan by rememberUpdatedState(onPan)
    val zoom by rememberUpdatedState(onZoom)
    val reset by rememberUpdatedState(onReset)
    return pointerInput(vertical) {
        fun Offset.along() = if (vertical) y else x
        var lastTapUp = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var moved = false
            var multi = false
            while (true) {
                val e = awaitPointerEvent()
                val pressed = e.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    multi = true
                    val a = pressed[0]; val b = pressed[1]
                    val prev = abs(a.previousPosition.along() - b.previousPosition.along())
                    val now = abs(a.position.along() - b.position.along())
                    if (prev > 20f && now > 20f) zoom(now / prev, (a.position.along() + b.position.along()) / 2f)
                } else {
                    val c = pressed[0]
                    if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    if (moved) pan(c.position.along() - c.previousPosition.along())
                }
                e.changes.forEach { it.consume() }
            }
            if (!moved && !multi) {
                val now = System.currentTimeMillis()
                if (now - lastTapUp < viewConfiguration.doubleTapTimeoutMillis) { reset(); lastTapUp = 0L } else lastTapUp = now
            }
        }
    }
}
