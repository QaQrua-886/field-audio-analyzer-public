package com.fieldaudio.analyzer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class Module { WAVE, SPEC, FFT }

/** 显示哪些模块；所有文件共用一套，至少勾一个。 */
data class Modules(val wave: Boolean = true, val spec: Boolean = true, val fft: Boolean = true) {
    val time: Boolean get() = wave || spec

    fun toggle(m: Module): Modules {
        val next = when (m) {
            Module.WAVE -> copy(wave = !wave)
            Module.SPEC -> copy(spec = !spec)
            Module.FFT -> copy(fft = !fft)
        }
        return if (next.wave || next.spec || next.fft) next else this
    }
}

/** 显示区怎么摆。rows = 要画时间类模块（波形 / 时频图）的文件。 */
sealed interface LayoutPlan {
    /** 宽屏：左文件行，右 FFT（fft = false 时文件行占满宽度）。 */
    data class SideBySide(val rows: List<FileId>, val fft: Boolean) : LayoutPlan
    /** 窄屏且同时有时间类模块和 FFT：顶部"图 | FFT"切换。 */
    data class Paged(val rows: List<FileId>) : LayoutPlan
    /** 窄屏只有时间类模块。 */
    data class RowsOnly(val rows: List<FileId>) : LayoutPlan
    /** 只有 FFT（只勾了 FFT，或没有显示的文件但勾了 FFT）。 */
    data object FftOnly : LayoutPlan
    /** 没有可画的内容（显示"打开文件 / 勾选文件"提示）。 */
    data object Empty : LayoutPlan
}

fun layoutPlan(wide: Boolean, m: Modules, shown: List<FileId>): LayoutPlan {
    val time = m.time && shown.isNotEmpty()
    return when {
        !time && m.fft -> LayoutPlan.FftOnly
        !time -> LayoutPlan.Empty
        wide -> LayoutPlan.SideBySide(shown, m.fft)
        m.fft -> LayoutPlan.Paged(shown)
        else -> LayoutPlan.RowsOnly(shown)
    }
}

/** 只剩一张图（一个文件的一个时间类模块，或只有 FFT）时占满内容区，去掉卡片边距。 */
fun fillsWindow(m: Modules, shown: List<FileId>): Boolean =
    (!m.time && m.fft) || (!m.fft && shown.size == 1 && (m.wave xor m.spec))

/** 一个文件行的最小高度：只有波形 120dp，有时频图 160dp，两者都有 280dp。 */
fun minRowHeight(m: Modules): Dp = when {
    m.wave && m.spec -> 280.dp
    m.spec -> 160.dp
    else -> 120.dp
}

/** 跳转后基准、NG 两行排到最前（其余保持原顺序）；窄屏图区滑动会被绘图手势占用，放前面才看得到。 */
fun focusOrder(rows: List<FileId>, pair: Pair<FileId, FileId>?): List<FileId> {
    if (pair == null) return rows
    val front = listOf(pair.first, pair.second).filter { it in rows }
    return front + rows.filter { it !in front }
}
