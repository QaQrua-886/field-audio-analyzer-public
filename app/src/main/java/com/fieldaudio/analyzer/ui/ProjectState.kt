package com.fieldaudio.analyzer.ui

/** 对比参照：当前项目的金样组，或临时基准文件。 */
enum class RefMode { GOLDEN, BASELINE }

/** 没有金样 → 只能用临时基准；有金样且用户没选过 → 默认金样组；否则按用户选择。 */
fun refModeFor(hasGoldens: Boolean, chosen: RefMode?): RefMode = when {
    !hasGoldens -> RefMode.BASELINE
    chosen == null -> RefMode.GOLDEN
    else -> chosen
}

/**
 * 要对比的文件。BASELINE：基准以外的文件，只开两个时就是另一个，否则取显示的；
 * GOLDEN：所有显示的文件（含基准），只开一个文件时就是它。
 */
fun compareTargets(shown: List<FileId>, all: List<FileId>, baseline: FileId?, mode: RefMode): List<FileId> = when (mode) {
    RefMode.GOLDEN -> if (all.size == 1) all else shown.filter { it in all }
    RefMode.BASELINE -> {
        if (baseline == null) emptyList() else {
            val others = all.filter { it != baseline }
            if (others.size == 1) others else others.filter { it in shown }
        }
    }
}
