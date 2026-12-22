package com.fieldaudio.analyzer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RosterTest {

    private fun rosterOf(n: Int): Roster {
        var r = Roster()
        repeat(n) { i -> r = r.add("f$i")!!.first }
        return r
    }

    @Test fun addAssignsLowestFreeIdAndFirstIsBaseline() {
        val r = rosterOf(3)
        assertEquals(listOf(1, 2, 3), r.entries.map { it.id.n })
        assertEquals(FileId(1), r.baseline)
        // 第 3 个文件默认不显示，不抢当前文件（否则播放 / 增益会作用到看不见的文件上）
        assertEquals(FileId(2), r.current)
        assertEquals(listOf(FileId(1), FileId(2)), r.shownIds)
    }

    @Test fun showingAHiddenFileWhenNothingCurrentMakesItCurrent() {
        val r = rosterOf(1).setShown(FileId(1), false).add("b")!!.first
        // 没有显示的文件时新文件被显示，并成为当前文件
        assertEquals(FileId(2), r.current)
    }

    @Test fun addReturnsNullWhenFull() {
        val r = rosterOf(MAX_FILES)
        assertNull(r.add("x"))
        assertEquals(0, r.freeSlots())
        assertEquals(2, rosterOf(8).freeSlots())
    }

    @Test fun idsAreReusedAfterRemove() {
        val r = rosterOf(3).remove(FileId(2))
        assertEquals(FileId(2), r.add("again")!!.second)
    }

    @Test fun removingBaselinePromotesLowestRemaining() {
        assertEquals(FileId(2), rosterOf(3).remove(FileId(1)).baseline)
    }

    @Test fun removingCurrentPrefersShownFile() {
        val r = rosterOf(3).setCurrent(FileId(1)).remove(FileId(1))
        assertEquals(FileId(2), r.current)
        // 没有已显示的文件时退回编号最小的文件
        val r2 = rosterOf(3).setShown(FileId(2), false).setCurrent(FileId(1)).remove(FileId(1))
        assertEquals(FileId(2), r2.current)
    }

    @Test fun removingLastClearsBaselineAndCurrent() {
        val r = rosterOf(1).remove(FileId(1))
        assertNull(r.baseline); assertNull(r.current)
        assertTrue(r.entries.isEmpty())
    }

    @Test fun setShownAndBaselineAreIndependent() {
        val r = rosterOf(3).setBaseline(FileId(3)).setShown(FileId(3), false)
        assertEquals(FileId(3), r.baseline)
        assertFalse(r.entry(FileId(3))!!.shown)
    }
}
