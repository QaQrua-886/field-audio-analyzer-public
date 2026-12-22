package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.library.MatchResult
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.library.TypeGuess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryTextTest {
    private val g = TypeGuess("t1", 87, listOf("a", "b", "c"), false)
    private fun res(vararg gs: TypeGuess, unknown: Boolean = false, statsOnly: Boolean = false) = MatchResult(gs.toList(), unknown, statsOnly, emptyList())
    private val names: (String) -> String = { mapOf("t1" to "底噪大").getValue(it) }

    @Test fun guessTextPlain() = assertEquals("可能是：底噪大（相似度 87%，参考样本 3 条）", guessText(g, "底噪大"))

    @Test fun guessTextFewSamples() =
        assertEquals("可能是：底噪大（相似度 87%，参考样本 3 条），样本少，仅供参考", guessText(g.copy(fewSamples = true), "底噪大"))

    @Test fun headlineNoProject() = assertNull(matchHeadline(res(g), false, names))

    @Test fun headlineEmptyLibrary() = assertEquals("缺陷库还没有样本", matchHeadline(null, true, names))

    @Test fun headlineUnknown() = assertEquals("未见过的问题类型", matchHeadline(res(g, unknown = true), true, names))

    @Test fun headlineOk() =
        assertEquals("可能是：正常（OK）（相似度 87%，参考样本 3 条）", matchHeadline(res(g.copy(typeId = OK_TYPE)), true, names))

    @Test fun headlineStatsOnly() =
        assertEquals("可能是：底噪大（相似度 87%，参考样本 3 条）\n（对不齐，仅按统计特征匹配）", matchHeadline(res(g, statsOnly = true), true, names))
}
