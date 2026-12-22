package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.library.MatchResult
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.library.TypeGuess
import com.fieldaudio.analyzer.library.DiagnosticBands
import com.fieldaudio.analyzer.library.ambiguous
import com.fieldaudio.analyzer.library.diagnose
import com.fieldaudio.analyzer.compare.CompareReport

/** 一个可能类型的文字。 */
fun guessText(g: TypeGuess, typeName: String): String =
    "可能是：$typeName（相似度 ${g.similarity}%，参考样本 ${g.refs.size} 条）" + if (g.fewSamples) "，样本少，仅供参考" else ""

/**
 * "可能的问题"卡片的标题行。没有当前项目 → null（卡片只显示"先新建项目"）。
 * [typeName] 把类型 ID 换成名称；OK 类型固定显示"正常（OK）"。
 */
fun matchHeadline(r: MatchResult?, hasProject: Boolean, typeName: (String) -> String = { it }): String? {
    if (!hasProject) return null
    if (r == null) return "缺陷库还没有样本"
    val head = when {
        r.unknown -> "未见过的问题类型"
        r.guesses.isEmpty() -> "缺陷库还没有样本"
        r.ambiguous() -> "候选接近，需复核 · " + r.guesses.take(2).joinToString(" / ") {
            (if (it.typeId == OK_TYPE) "正常（OK）" else typeName(it.typeId)) + " " + it.similarity + "%"
        }
        else -> r.guesses[0].let { g -> guessText(g, if (g.typeId == OK_TYPE) "正常（OK）" else typeName(g.typeId)) }
    }
    return if (r.statsOnly) "$head\n（对不齐，仅按统计特征匹配）" else head
}

fun diagnosticText(report: CompareReport, match: MatchResult?, bands: DiagnosticBands?, name: (String) -> String): String =
    listOfNotNull(matchHeadline(match, match != null, name), imageText(match, name), "现场排查建议",
        diagnose(report, match, bands ?: DiagnosticBands()).text).joinToString("\n")

fun imageText(result: MatchResult?, name: (String) -> String): String {
    val prefix = "时频图识别 · "
    val image = result?.image ?: return prefix + "需要项目内的标注差异图"
    val g = image.guess ?: return prefix + image.reason
    val feature = result.guesses.firstOrNull()
    val cross = when {
        feature == null || result.ambiguous() -> "特征分类未确定"
        feature.typeId == g.typeId -> "与特征首选一致"
        else -> "与特征首选不同，请复核"
    }
    val label = if (g.typeId == OK_TYPE) "正常（OK）" else name(g.typeId)
    return prefix + label + " · 图像相似度 " + g.similarity + "% · " + cross +
        (if (g.fewSamples) "（图像样本少）" else "") + (image.fileName?.let { "\n参考图来自 " + it } ?: "")
}
