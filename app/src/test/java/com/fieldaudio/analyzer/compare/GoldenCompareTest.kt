package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoldenCompareTest {
    private val rate = 48000
    private val sec = 10.0
    private val frames = (sec * rate).toLong()
    private val sw = sweep(rate, 1.0, 6.0)

    private fun gain(db: Double, f: (Long) -> Float): (Long) -> Float { val g = db(db).toFloat(); return { p -> f(p) * g } }
    private fun ok(seed: Long, gainDb: Double, delay: Double) = sum(noise(seed, -70.0), gain(gainDb, delayed(rate, delay, sw)))

    private val okSources = listOf(ok(11, 0.0, 0.0), ok(12, 3.0, 0.2), ok(13, -3.0, 0.35))

    private val goldens: List<Golden> by lazy {
        val out = ArrayList<Golden>()
        okSources.forEachIndexed { i, f ->
            val r = registerGolden(out.firstOrNull(), FnSource(frames, f), rate, frames, 0, "ok$i.wav", "g$i", i.toLong())
            out += (r as RegisterResult.Ok).golden
        }
        out
    }
    private val group by lazy { goldenReference(goldens) }

    private fun vsGroup(ng: (Long) -> Float, ngSec: Double = sec, sens: Sensitivity = Sensitivity.MID): CompareReport {
        val nf = (ngSec * rate).toLong()
        return compare(group, null, rate, frames, FnSource(nf, ng), rate, nf, sens)
    }

    private fun CompareReport.dump() = findings.joinToString("\n") { "${it.source} ${it.region} ${it.text}" } + "\nnotes=$notes\n${conclusion.text}"

    private val fourth = ok(14, 2.5, 0.12)

    @Test fun fourthOkWithSameVariationIsSame() {
        for (sens in Sensitivity.entries) {
            val r = vsGroup(fourth, sens = sens)
            assertEquals("$sens\n" + r.dump(), Verdict.SAME, r.conclusion.verdict)
        }
        val r = vsGroup(fourth)
        assertEquals("参照：金样组（3 个）", r.notes.first())
    }

    /** +2.5 dB 在中灵敏度（频带阈值 4 dB）下单基准也不报，用高灵敏度（2 dB）证明金样组确实吸收了正常波动。 */
    @Test fun groupAbsorbsVariationThatSingleFlags() {
        val src = FnSource(frames, okSources[0])
        val r = compare(singleReference(fingerprint(src, rate, 0, frames)), src, rate, frames, FnSource(frames, fourth), rate, frames, Sensitivity.HIGH)
        assertNotEquals(r.dump(), Verdict.SAME, r.conclusion.verdict)
    }

    @Test fun noiseRiseStillFoundAgainstGroup() {
        val r = vsGroup(sum(noise(15, -50.0), delayed(rate, 0.12, sw)))
        assertEquals(r.dump(), Verdict.DIFFERENT, r.conclusion.verdict)
        assertTrue(r.dump(), r.conclusion.text.contains("底噪偏大"))
    }

    @Test fun humStillFoundAgainstGroup() {
        val r = vsGroup(sum(ok(16, 0.0, 0.12), tone(rate, 50.0, -40.0)))
        assertTrue(r.dump(), r.conclusion.text.contains("50.0 Hz"))
    }

    @Test fun groupWithoutAudioAligns() {
        val r = vsGroup(ok(17, 0.0, 0.12))
        assertTrue(r.alignment.reliable)
        assertEquals(0.12, r.alignment.delaySec, 0.002)
    }

    @Test fun partialOverlapAgainstGroupSkipsActiveBands() {
        val r = vsGroup(ok(18, 0.0, 0.0), ngSec = 4.0)
        assertTrue(r.dump(), r.notes.any { it.contains("有效信号段频带未比较") })
        assertFalse(r.dump(), r.findings.any { it.source == Source.FFT && it.region == Region.ACTIVE })
    }

    /** 删掉第一个金样后，第二个（相对原锚点延时 0.2 s）成为"锚点"：对齐结果仍要在原锚点时间轴上。 */
    @Test fun anchorRemovedStillAligns() {
        val ref = goldenReference(goldens.drop(1))
        val r = compare(ref, null, rate, frames, FnSource(frames, ok(19, 0.0, 0.12)), rate, frames, Sensitivity.MID)
        assertTrue(r.dump(), r.alignment.reliable)
        assertEquals(0.12, r.alignment.delaySec, 0.003)
        assertEquals(r.dump(), Verdict.SAME, r.conclusion.verdict)
    }

    @Test fun registerAgainstShiftedAnchorStaysOnAnchorTimeline() {
        val r = registerGolden(goldens[1], FnSource(frames, ok(20, 0.0, 0.5)), rate, frames, 0, "x.wav", "x", 9L)
        assertEquals(0.5, (r as RegisterResult.Ok).golden.delayToAnchorSec, 0.003)
    }
}
