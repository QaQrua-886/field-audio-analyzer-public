package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.library.MatchResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 同一个 run 先后发起两次匹配，旧的后完成时不能覆盖新的（Final Important #3）。 */
class CompareRunMatchTest {
    private fun res() = MatchResult(emptyList(), false, false, emptyList())

    @Test fun olderMatchFinishingLateIsIgnored() {
        val run = CompareRun(FileId(1), FileId(0), "ng", "base")
        val g1 = run.beginMatch(); val g2 = run.beginMatch()
        assertFalse(run.matchReady)
        val newer = res(); val older = res()
        assertTrue(run.finishMatch(g2, newer))
        assertFalse(run.finishMatch(g1, older))
        assertSame(newer, run.match); assertTrue(run.matchReady)
    }

    @Test fun olderFinishingFirstStaysNotReady() {
        val run = CompareRun(FileId(1), FileId(0), "ng", "base")
        val g1 = run.beginMatch(); val g2 = run.beginMatch()
        assertFalse(run.finishMatch(g1, res()))
        assertFalse(run.matchReady)
        assertTrue(run.finishMatch(g2, res()))
    }
}
