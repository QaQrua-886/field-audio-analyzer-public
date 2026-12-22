package com.fieldaudio.analyzer.ui

import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** 选区 [start, end)，单位帧。拖动方向可能相反，用 [lo]/[hi] 取规范值。 */
data class Selection(val start: Long, val end: Long) {
    val lo: Long get() = minOf(start, end)
    val hi: Long get() = maxOf(start, end)
}

/** 播放、FFT、保存的作用范围：有选区用选区（夹到文件内），否则整个文件。 */
fun exportRange(selection: Selection?, frameCount: Long): Pair<Long, Long> {
    if (selection == null) return 0L to frameCount
    val lo = selection.lo.coerceIn(0, frameCount)
    val hi = selection.hi.coerceIn(0, frameCount)
    return if (hi > lo) lo to hi else 0L to frameCount
}

private val TIME = DateTimeFormatter.ofPattern("HHmmss")

/** 默认保存名 `原名_片段_HHmmss.wav`（去掉原扩展名）。 */
fun defaultSaveName(original: String, now: LocalTime): String {
    val dot = original.lastIndexOf('.')
    val base = if (dot > 0) original.substring(0, dot) else original
    return "${base}_片段_${now.format(TIME)}.wav"
}
