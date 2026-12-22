package com.fieldaudio.analyzer.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MatchTest {
    private val dims = FEATURE_NAMES.size
    /** 三类缺陷各在 5 个不同的维上偏移 10。 */
    private val classDims = mapOf("noise" to (10..14).toList(), "hum" to listOf(0, 1, 2, 20, 22), "pulse" to (33..37).toList())

    private fun vec(cls: String?, seed: Int, jitter: Float = 1f): FloatArray {
        val r = Random(seed)
        val v = FloatArray(dims) { (r.nextFloat() * 2 - 1) * jitter }
        cls?.let { classDims.getValue(it).forEach { d -> v[d] += 10f } }
        return v
    }

    private fun sample(id: String, cls: String, seed: Int, ver: Int = LIB_FEATURE_VERSION) = LibSample(id, setOf(cls), vec(cls, seed), ver, "")

    private val lib = classDims.keys.flatMap { c -> (0 until 5).map { sample("$c$it", c, c.hashCode() + it) } }

    @Test fun threeClassesClassified() {
        for (c in classDims.keys) {
            val r = matchDefects(vec(c, 9999 + c.length), lib)!!
            assertFalse(r.unknown)
            assertEquals(c, r.guesses.first().typeId)
            assertTrue("${r.guesses}", r.guesses.first().similarity >= 50)
            assertFalse(r.guesses.first().fewSamples)
            assertEquals(3, r.closestDiffs.size)
        }
    }

    @Test fun farQueryIsUnknown() {
        val q = FloatArray(dims) { 30f }
        val r = matchDefects(q, lib)!!
        assertTrue(r.unknown); assertTrue(r.guesses.isEmpty())
    }

    @Test fun fewSamplesFlagged() {
        val small = lib.filter { it.labels.first() != "hum" } + sample("h0", "hum", 1) + sample("h1", "hum", 2)
        val g = matchDefects(vec("hum", 77), small)!!.guesses.first()
        assertEquals("hum", g.typeId); assertTrue(g.fewSamples)
    }

    @Test fun oldVersionExcluded() {
        assertNull(matchDefects(vec("hum", 1), lib.map { LibSample(it.id, it.labels, it.features, 0, "") }))
    }

    @Test fun singleSampleNoNaN() {
        val s = sample("only", "noise", 5)
        val r = matchDefects(s.features.copyOf(), listOf(s))!!
        assertEquals(100, r.guesses.single().similarity)
        assertTrue(r.closestDiffs.none { it.second.isNaN() })
    }

    @Test fun missingDimsIgnored() {
        val q = vec("pulse", 4242).also { for (d in MAP_POS_START..MAP_IMPULSIVE) it[d] = Float.NaN }
        val r = matchDefects(q, lib)!!
        assertTrue(r.statsOnly)
        assertEquals("pulse", r.guesses.first().typeId)
    }

    /** 设计文档 §7：合成的三类缺陷（底噪升高 / 50 Hz / 脉冲），每类 3 个样本，第 4 个判对。 */
    @Test fun endToEndSyntheticDefects() {
        fun pulse(seed: Long): (Int) -> (Long) -> Float = { r ->
            com.fieldaudio.analyzer.compare.sum(com.fieldaudio.analyzer.compare.noise(seed, -70.0),
                com.fieldaudio.analyzer.compare.delayed(r, 0.12, com.fieldaudio.analyzer.compare.sweep(r, 1.0, 6.0)),
                com.fieldaudio.analyzer.compare.gate(r, 2.0 + seed % 5, 0.01, com.fieldaudio.analyzer.compare.noise(seed + 100, -6.0)))
        }
        val kinds: Map<String, (Long) -> (Int) -> (Long) -> Float> = mapOf("noise" to { sd -> noiseRise(sd) }, "hum" to { sd -> hum(sd) }, "pulse" to { sd -> pulse(sd) })
        val samples = kinds.flatMap { (c, f) -> (1L..3L).map { LibSample("$c$it", setOf(c), defectFeatures(synthReport(f(it * 10))), LIB_FEATURE_VERSION, "") } }
        for ((c, f) in kinds) {
            val r = matchDefects(defectFeatures(synthReport(f(77))), samples)!!
            assertFalse("$c unknown: ${r.closestDiffs}", r.unknown)
            assertEquals("$c: ${r.guesses}", c, r.guesses.first().typeId)
        }
    }

    /** 与唯一样本每维都差 [z] 个标准差的查询（RMS 距离 = z）。 */
    private fun offset(s: LibSample, z: Float) = FloatArray(dims) { s.features[it] + z * FEATURE_FLOOR[it] }

    /** 相似度 8%（真机：削波文件被报成 noise 8%）→ 未见过的问题类型。 */
    @Test fun lowSimilarityIsUnknown() {
        val s = sample("only", "noise", 5)
        val r = matchDefects(offset(s, 2.25f), listOf(s))!!
        assertTrue("${r.guesses}", r.unknown); assertTrue(r.guesses.isEmpty())
    }

    /** 相似度 35% 仍是候选。 */
    @Test fun similarityAboveThresholdIsGuess() {
        val s = sample("only", "noise", 5)
        val r = matchDefects(offset(s, 1.449f), listOf(s))!!
        assertFalse(r.unknown); assertEquals(35, r.guesses.single().similarity)
    }

    /** 低于 30% 的次要候选不列出。 */
    @Test fun weakSecondaryGuessesDropped() {
        val a = sample("a", "noise", 5)
        val b = LibSample("b", setOf("hum"), offset(a, 2.25f), LIB_FEATURE_VERSION, "")
        val r = matchDefects(a.features.copyOf(), listOf(a, b))!!
        assertEquals(listOf("noise"), r.guesses.map { it.typeId })
    }
}
