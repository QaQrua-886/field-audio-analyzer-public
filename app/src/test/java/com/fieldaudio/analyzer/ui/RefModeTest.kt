package com.fieldaudio.analyzer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RefModeTest {
    private val a = FileId(1); private val b = FileId(2); private val c = FileId(3)

    @Test fun refModeDefaults() {
        assertEquals(RefMode.BASELINE, refModeFor(false, null))
        assertEquals(RefMode.BASELINE, refModeFor(false, RefMode.GOLDEN))
        assertEquals(RefMode.GOLDEN, refModeFor(true, null))
        assertEquals(RefMode.BASELINE, refModeFor(true, RefMode.BASELINE))
        assertEquals(RefMode.GOLDEN, refModeFor(true, RefMode.GOLDEN))
    }

    @Test fun goldenTargetsIncludeBaseline() {
        assertEquals(listOf(a, b), compareTargets(listOf(a, b), listOf(a, b, c), a, RefMode.GOLDEN))
    }

    @Test fun goldenSingleOpenFile() {
        assertEquals(listOf(a), compareTargets(emptyList(), listOf(a), null, RefMode.GOLDEN))
        assertEquals(listOf(a), compareTargets(listOf(a), listOf(a), a, RefMode.GOLDEN))
    }

    @Test fun baselineRulesUnchanged() {
        // 只开两个文件：另一个（即使没显示）
        assertEquals(listOf(b), compareTargets(listOf(a), listOf(a, b), a, RefMode.BASELINE))
        // 多个文件：显示的非基准文件
        assertEquals(listOf(c), compareTargets(listOf(a, c), listOf(a, b, c), a, RefMode.BASELINE))
        assertEquals(emptyList<FileId>(), compareTargets(listOf(a), listOf(a, b, c), null, RefMode.BASELINE))
    }
}
