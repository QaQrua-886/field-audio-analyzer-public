package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.library.MatchResult

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.compare.TimeRange
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.fieldaudio.analyzer.ui.theme.Palette

/** 跳转时最短显示时长（秒）。 */
const val JUMP_MIN_SEC = 0.2

/** 时频图 / 波形上的高亮框（帧 + 可选频段）。 */
data class HighlightBox(val startFrame: Long, val endFrame: Long, val loHz: Double?, val hiHz: Double?, val selected: Boolean)

enum class RunState(val label: String) { QUEUED("排队"), RUNNING("对比中"), DONE("完成"), CANCELLED("已取消"), FAILED("失败") }

/** 一个 NG 的对比运行。state / report 是 Compose 状态。[baseId] = null 表示参照是金样组（[baseName] 如"金样组（3 个）"）。 */
class CompareRun(val ngId: FileId, val baseId: FileId?, val ngName: String, baseName: String) {
    /** 金样组时先按元数据显示个数，金样读进来后改成实际参与计算的个数。 */
    var baseName by mutableStateOf(baseName)
    var state by mutableStateOf(RunState.QUEUED)
    var report by mutableStateOf<CompareReport?>(null)
    var error by mutableStateOf<String?>(null)
    /** 缺陷库里最像的类型；null 且 [matchReady] = 库里没有可用样本 / 没有项目。 */
    var match by mutableStateOf<MatchResult?>(null)
    var matchReady by mutableStateOf(false)
        private set
    /** 匹配代数（只在主线程上读写）：后发起的匹配作废先发起的，旧结果晚到也不覆盖。 */
    private var matchGen = 0

    /** 发起一次匹配，返回它的代数。 */
    fun beginMatch(): Int { matchReady = false; return ++matchGen }

    /** 写回结果；不是最近一次发起的匹配时丢掉并返回 false。 */
    fun finishMatch(gen: Int, m: MatchResult?): Boolean {
        if (gen != matchGen) return false
        match = m; matchReady = true; return true
    }
}

/** 复制到剪贴板的结论：文件名、结论、前 10 条发现。 */
fun conclusionClipboard(run: CompareRun): String {
    val r = run.report ?: return "${run.ngName} vs ${run.baseName}：${run.state.label}"
    val sb = StringBuilder("${run.ngName} vs ${run.baseName}\n${r.conclusion.text}\n")
    // 表格用制表符分隔，粘贴到 Excel / WPS 表格会自动分列
    if (r.conclusion.rows.isNotEmpty()) {
        sb.append("\n问题类别\t位置\t差异\t来源\t条数\n")
        r.conclusion.rows.forEach { sb.append("${it.category}\t${it.where}\t${it.diff}\t${sourceLabel(it.source)}\t${it.count}\n") }
        sb.append("\n差异清单（前 10 条）\n")
    }
    r.findings.take(10).forEachIndexed { i, f -> sb.append("${i + 1}. [${sourceLabel(f.source)}] ${f.text}\n") }
    return sb.toString().trimEnd()
}

fun sourceLabel(s: com.fieldaudio.analyzer.compare.Source) = when (s) {
    com.fieldaudio.analyzer.compare.Source.FFT -> "FFT"
    com.fieldaudio.analyzer.compare.Source.TF -> "时频"
    com.fieldaudio.analyzer.compare.Source.WAVE -> "波形"
    com.fieldaudio.analyzer.compare.Source.ALIGN -> "对齐"
}

/** 波形上的高亮：对应时间段的淡色带。 */
fun DrawScope.drawHighlightBands(vp: TimeViewport, list: List<HighlightBox>) {
    val w = size.width; val h = size.height
    for (b in list) {
        val x0 = vp.frameToX(b.startFrame, w).coerceIn(0f, w); val x1 = vp.frameToX(b.endFrame, w).coerceIn(0f, w)
        if (x1 - x0 < 0.5f && (x0 <= 0f || x0 >= w)) continue
        val ww = maxOf(2f, x1 - x0)
        drawRect(Palette.Cursor.copy(alpha = if (b.selected) 0.22f else 0.10f), Offset(x0, 0f), Size(ww, h))
    }
}

/** 时频图上的高亮框：选中的实线（Palette.Cursor），其余虚线；没有频段的框占满高度。 */
fun DrawScope.drawHighlightBoxes(vp: TimeViewport, list: List<HighlightBox>, range: AxisRange, log: Boolean) {
    val w = size.width; val h = size.height
    val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
    for (b in list.sortedBy { it.selected }) {
        val x0 = vp.frameToX(b.startFrame, w); val x1 = maxOf(x0 + 2f, vp.frameToX(b.endFrame, w))
        if (x1 < 0f || x0 > w) continue
        val yTop = b.hiHz?.let { ((1 - range.fraction(it, log)) * h).toFloat() } ?: 0f
        val yBot = b.loHz?.let { ((1 - range.fraction(maxOf(it, 1.0), log)) * h).toFloat() } ?: h
        val t = yTop.coerceIn(0f, h); val bt = maxOf(t + 2f, yBot.coerceIn(0f, h))
        val stroke = if (b.selected) Stroke(2.dp.toPx()) else Stroke(1.2.dp.toPx(), pathEffect = dash)
        drawRect(if (b.selected) Palette.Cursor else Color(0xCCFFFFFF), Offset(x0, t), Size(x1 - x0, bt - t), style = stroke)
    }
}

/** [r] 前后各留 1/4 长度，至少 [JUMP_MIN_SEC]，再平移 / 夹到 [0, dur] 内。 */
private fun window(r: TimeRange, dur: Double): TimeRange {
    val pad = 0.25 * r.length
    var s = r.startSec - pad; var e = r.endSec + pad
    if (e - s < JUMP_MIN_SEC) { val c = (r.startSec + r.endSec) / 2; s = c - JUMP_MIN_SEC / 2; e = c + JUMP_MIN_SEC / 2 }
    val w = e - s
    if (w >= dur) return TimeRange(0.0, maxOf(0.0, dur))
    if (s < 0) { s = 0.0; e = w }
    if (e > dur) { e = dur; s = dur - w }
    return TimeRange(s, e)
}

/** 跳转窗口：参照窗和按 [toNg] 换算后的 NG 窗。 */
fun jumpWindow(ref: TimeRange, toNg: (Double) -> Double, refDur: Double, ngDur: Double): Pair<TimeRange, TimeRange> =
    window(ref, refDur) to window(TimeRange(toNg(ref.startSec), toNg(ref.endSec)), ngDur)
