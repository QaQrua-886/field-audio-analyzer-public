package com.fieldaudio.analyzer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.setValue

private const val MIN_VISIBLE_FRAMES = 32.0

/** 一个文件的可见时间范围（同一文件的波形与时频图共用）。用 Double 保存，缩放拖动不累积取整误差。 */
class TimeViewport(val frameCount: Long) {
    private val total = maxOf(1L, frameCount).toDouble()

    var start by mutableDoubleStateOf(0.0)
        private set
    var visible by mutableDoubleStateOf(total)
        private set

    val startFrame: Long get() = start.toLong()
    val framesVisible: Long get() = maxOf(1L, visible.toLong())
    val endFrame: Long get() = (start + visible).toLong()

    /** factor > 1 放大。锚点（手指位置）下的帧保持不动。 */
    fun zoom(factor: Float, anchorX: Float, width: Float) {
        if (width <= 0f || factor <= 0f) return
        val anchor = start + anchorX / width * visible
        val nv = (visible / factor).coerceIn(minOf(MIN_VISIBLE_FRAMES, total), total)
        visible = nv
        start = clampStart(anchor - anchorX / width * nv)
    }

    /** 手指向右拖 dx 像素，内容跟着向右移动。 */
    fun pan(dxPx: Float, width: Float) {
        if (width <= 0f) return
        start = clampStart(start - dxPx / width * visible)
    }

    fun show(from: Long, to: Long) {
        visible = (to - from).toDouble().coerceIn(minOf(MIN_VISIBLE_FRAMES, total), total)
        start = clampStart(from.toDouble())
    }

    fun reset() { visible = total; start = 0.0 }

    fun xToFrame(x: Float, width: Float): Long =
        (start + x / width * visible).toLong().coerceIn(0L, maxOf(0L, frameCount - 1))

    fun frameToX(f: Long, width: Float): Float = ((f - start) / visible * width).toFloat()

    private fun clampStart(s: Double) = s.coerceIn(0.0, maxOf(0.0, total - visible))
}
