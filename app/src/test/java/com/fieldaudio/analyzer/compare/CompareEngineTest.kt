package com.fieldaudio.analyzer.compare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompareEngineTest {
    private val rate = 48000
    private val sw = sweep(rate, 1.0, 6.0)
    /** 参照：1 s 底噪 + 6 s 扫频 + 3 s 底噪。 */
    private val ref = sum(noise(1, -70.0), sw)
    /** 正常 NG：同一信号，延时 120 ms，底噪是另一份独立噪声。 */
    private val ngOk = sum(noise(9, -70.0), delayed(rate, 0.12, sw))

    private fun run(
        ngF: (Long) -> Float, refF: (Long) -> Float = ref, refSec: Double = 10.0, ngSec: Double = 10.0,
        refRate: Int = rate, ngRate: Int = rate, sens: Sensitivity = Sensitivity.MID,
        fromSec: Double = 0.0, toSec: Double = refSec,
    ): CompareReport {
        val rf = (refSec * refRate).toLong(); val nf = (ngSec * ngRate).toLong()
        val refSrc = FnSource(rf, refF)
        val fp = fingerprint(refSrc, refRate, (fromSec * refRate).toLong(), (toSec * refRate).toLong())
        return compare(singleReference(fp), refSrc, refRate, rf, FnSource(nf, ngF), ngRate, nf, sens)
    }

    private fun CompareReport.dump() = findings.joinToString("\n") { "${it.source} ${it.region} ${it.text} score=${it.score}" } + "\nnotes=$notes"

    @Test fun noiseRiseIsReportedInNoiseRegionOnly() {
        val r = run(sum(noise(9, -50.0), delayed(rate, 0.12, sw)))
        assertTrue(r.dump(), r.findings.any { it.source == Source.FFT && it.region == Region.NOISE && it.deltaDb > 0 })
        assertFalse(r.dump(), r.findings.any { it.source == Source.FFT && it.region == Region.ACTIVE && it.kind != Kind.NEW_PEAK })
    }

    @Test fun humIsTopFinding() {
        val r = run(sum(ngOk, tone(rate, 50.0, -40.0)))
        assertTrue(r.dump(), r.findings.first().text.contains("50"))
    }

    @Test fun pulseFoundWithTime() {
        val r = run(sum(ngOk, gate(rate, 8.12, 0.01, noise(5, -6.0))))
        assertTrue(r.dump(), r.findings.any {
            (it.shape == Shape.BROAD_SHORT || it.kind == Kind.IMPULSE) &&
                it.refTime != null && it.refTime.startSec <= 8.05 && it.refTime.endSec >= 7.95 &&
                it.refTime.startSec >= 7.8 && it.refTime.endSec <= 8.2
        })
    }

    @Test fun twoNormalRecordingsAreQuiet() {
        val r = run(ngOk)
        assertTrue(r.dump(), r.alignment.reliable)
        assertEquals(0.12, r.alignment.delaySec, 0.002)
        assertTrue(r.dump(), r.findings.all { kotlin.math.abs(it.deltaDb) < 6f })
        assertTrue(r.dump(), r.findings.size <= 2)
    }

    /** 反目标（长文件）：10 分钟两段正常录音。底噪格子的随机深谷不能被报成"缺失"或"NG 高"。约 15 s。 */
    @Test fun tenMinuteNormalPairIsQuiet() {
        val n = 600L * rate
        val s = sweep(rate, 1.0, 590.0); val d = delayed(rate, 0.12, s)
        val n1 = noise(1, -70.0); val n9 = noise(9, -70.0)
        val ra = FloatArray(n.toInt()) { n1(it.toLong()) + s(it.toLong()) }
        val na = FloatArray(n.toInt()) { n9(it.toLong()) + d(it.toLong()) }
        val refSrc = FnSource(n) { ra[it.toInt()] }
        val r = compare(singleReference(fingerprint(refSrc, rate, 0, n)), refSrc, rate, n, FnSource(n) { na[it.toInt()] }, rate, n, Sensitivity.MID)
        assertEquals(r.dump(), Verdict.SAME, r.conclusion.verdict)
    }

    @Test fun partialOverlap() {
        val r = run(ngOk, ngSec = 6.0)
        assertTrue(r.notes.toString(), r.notes.any { it.contains("未重叠") })
    }

    @Test fun silentFilesDoNotCrash() {
        val r = run({ 0f }, refF = { 0f })
        assertFalse(r.alignment.reliable)
        assertTrue(r.notes.toString(), r.notes.any { it.contains("无法可靠对齐") })
        assertTrue(r.findings.none { it.deltaDb.isNaN() || it.score.isNaN() })
        assertTrue(r.conclusion.text.contains("仅供参考"))
    }

    @Test fun differentRates() {
        val refF = sum(noise(1, -70.0), sweep(44100, 1.0, 6.0))
        val ngF = sum(noise(9, -70.0), delayed(48000, 0.08, sweep(48000, 1.0, 6.0)))
        val r = run(ngF, refF = refF, refRate = 44100)
        assertTrue(r.notes.toString(), r.notes.any { it.contains("采样率不同") })
        assertTrue(r.dump(), r.findings.all { (it.freq?.second ?: 0.0) <= 22050.0 + 1e-6 })
    }

    @Test fun baselineSelectionLimitsRange() {
        val r = run(sum(noise(9, -50.0), delayed(rate, 0.12, sw)), fromSec = 1.0, toSec = 4.0)
        assertTrue(r.dump(), r.findings.isNotEmpty())
        r.findings.mapNotNull { it.refTime }.forEach { assertTrue(r.dump(), it.startSec >= 0.95 && it.endSec <= 4.05) }
    }

    @Test fun manySmallTfDiffsAreCappedWithNote() {
        // 底噪段里 30 个 −30 dB 小咔嗒（参照时间 0.1–0.9 s 与 7.2–9.8 s），各自形成一个时频差异区域
        val times = (0 until 7).map { 0.1 + it * 0.12 } + (0 until 23).map { 7.2 + it * 0.12 }
        val pulses = times.mapIndexed { i, t -> gate(rate, t + 0.12, 0.005, noise(100L + i, -30.0)) }
        val r = run(sum(ngOk, *pulses.toTypedArray()))
        assertTrue(r.dump(), r.alignment.reliable)
        assertTrue(r.dump(), r.findings.count { it.source == Source.TF } <= MAX_TF_FINDINGS)
        assertTrue(r.notes.toString(), r.notes.any { it.contains("未列出") })
    }

    @Test fun strongFindingMakesDifferentEvenIfNotTopScore() {
        fun f(d: Float, s: Float) = Finding(Source.TF, Region.NOISE, Kind.TF, null, null, d, Shape.OTHER, s, "x")
        val c = conclude(listOf(f(8f, 500f), f(30f, 100f)), true, Sensitivity.MID)
        assertEquals(Verdict.DIFFERENT, c.verdict)
    }

    @Test fun noOverlapIsNotReportedAsSame() {
        val r = run(ngOk, ngSec = 3.0, fromSec = 5.0, toSec = 8.0)
        assertTrue(r.dump(), r.alignment.reliable)
        assertEquals(r.dump(), Verdict.NONE, r.conclusion.verdict)
        assertTrue(r.conclusion.text, r.conclusion.text.contains("未做比较"))
    }

    @Test fun similarClipCountsAreNotADifference() {
        val loud = sweep(rate, 1.0, 6.0, ampDb = 1.0)
        // 两份独立 −40 dB 噪声让削波点数略有不同（几十点量级），这不该算差异
        val r = run(sum(noise(9, -40.0), delayed(rate, 0.12, loud)), refF = sum(noise(1, -40.0), loud))
        assertTrue(r.dump(), r.findings.none { it.kind == Kind.CLIP })
    }

    @Test fun sortedByScore() {
        val r = run(sum(noise(9, -50.0), delayed(rate, 0.12, sw), tone(rate, 50.0, -40.0)))
        assertTrue(r.findings.zipWithNext().all { (a, b) -> a.score >= b.score })
    }

    @Test fun conclusionNamesMainProblem() {
        val r = run(sum(noise(9, -50.0), delayed(rate, 0.12, sw)))
        assertEquals(r.dump(), Verdict.DIFFERENT, r.conclusion.verdict)
        assertTrue(r.conclusion.text, r.conclusion.text.startsWith("结论：有明显差异"))
        assertTrue(r.conclusion.text, r.conclusion.text.contains("底噪偏大"))
    }

    @Test fun conclusionSameForNormalPair() {
        val r = run(ngOk)
        assertEquals(r.dump(), Verdict.SAME, r.conclusion.verdict)
        assertTrue(r.conclusion.text.contains("未发现明显差异"))
    }

    @Test fun conclusionWarnsWhenUnaligned() {
        val r = run(noise(2, -40.0), refF = noise(1, -40.0), refSec = 5.0, ngSec = 5.0)
        assertTrue(r.conclusion.text, r.conclusion.text.contains("仅供参考"))
    }

    // —— 真机（红米 K80 Pro）发现的问题 ——
    private val clicks = listOf(2.5, 4.3, 8.12).mapIndexed { i, t -> gate(rate, t, 0.01, noise(40L + i, -6.0)) }

    @Test fun loudClicksAlignAndAreReportedAsClicks() {
        val r = run(sum(ngOk, *clicks.toTypedArray()))
        assertTrue(r.dump(), r.alignment.reliable)
        assertEquals(0.12, r.alignment.delaySec, 0.002)
        assertTrue(r.conclusion.text, r.conclusion.text.contains("主要问题：突发脉冲"))
        assertFalse(r.conclusion.text, r.conclusion.text.contains("底噪偏大"))
    }

    @Test fun noiseRiseConclusionNamesEachCategoryOnce() {
        val r = run(sum(noise(9, -50.0), delayed(rate, 0.12, sw)))
        assertTrue(r.conclusion.text, r.conclusion.text.contains("主要问题：底噪偏大"))
        assertEquals(r.conclusion.text, 1, Regex("底噪偏大").findAll(r.conclusion.text).count())
        assertFalse(r.conclusion.text, r.conclusion.text.contains("杂音"))
    }

    @Test fun humConclusionDoesNotCallItNoiseFloor() {
        val r = run(sum(ngOk, tone(rate, 50.0, -40.0)))
        assertTrue(r.conclusion.text, r.conclusion.text.contains("50.0 Hz"))
        assertFalse(r.conclusion.text, r.conclusion.text.contains("底噪偏大"))
    }

    @Test fun dropoutIsMainProblem() {
        val d = delayed(rate, 0.12, sw)
        val cut: (Long) -> Float = { p -> val t = p.toDouble() / rate; if (t in 3.32..3.42 || t in 5.62..5.72) 0f else d(p) }
        val r = run(sum(noise(9, -70.0), cut))
        assertTrue(r.conclusion.text, r.conclusion.text.contains("主要问题：信号缺失或中断（有效信号中断"))
    }

    @Test fun normalPairIsHighlySimilar() {
        val r = run(ngOk)
        assertTrue(r.dump() + " sim=${r.similarity}", (r.similarity ?: 0f) >= 0.8f)
    }

    // —— 结论表格与对比图 ——
    @Test fun conclusionTableHasOneRowPerCategory() {
        val r = run(sum(noise(9, -50.0), delayed(rate, 0.12, sw), tone(rate, 50.0, -40.0)))
        val rows = r.conclusion.rows
        assertTrue(rows.toString(), rows.isNotEmpty())
        assertEquals(rows.toString(), rows.size, rows.map { it.category }.distinct().size)
        assertTrue(rows.toString(), rows.any { it.category == "底噪偏大" })
        assertTrue(rows.toString(), rows.all { it.where.isNotBlank() && it.diff.isNotBlank() })
    }

    @Test fun sameVerdictHasNoTableRows() {
        assertTrue(run(ngOk).conclusion.rows.isEmpty())
    }

    @Test fun reportCarriesComparisonImages() {
        val r = run(sum(noise(9, -50.0), delayed(rate, 0.12, sw)))
        val m = r.diffMap!!
        assertTrue(m.cols in 1..DIFF_MAP_MAX_COLS)
        assertEquals(m.rows * m.cols, m.db.size)
        assertTrue("NG 底噪高 20 dB，差异图应有大的正值", m.db.max() > 10f)
        assertEquals(r.spectra.map { it.label }.toString(), listOf("底噪段", "有效信号段"), r.spectra.map { it.label })
    }

    @Test fun unalignedReportHasNoDiffMap() {
        val r = run(noise(2, -40.0), refF = noise(1, -40.0), refSec = 5.0, ngSec = 5.0)
        assertTrue(r.diffMap == null)
    }

    @Test fun humRowNamesPeakFrequency() {
        val r = run(sum(ngOk, tone(rate, 50.0, -40.0)))
        assertTrue(r.conclusion.rows.toString(), r.conclusion.rows.first().where.contains("50.0 Hz"))
    }

    @Test fun waveDeltaAndImagePresent() {
        val r = run(ngOk)
        assertTrue(r.wave != null && kotlin.math.abs(r.wave!!.rmsDb) < 1f)
        assertEquals(DIFF_IMAGE_ROWS, r.diffImage!!.rows)
        val u = run(noise(2, -40.0), refF = noise(1, -40.0), refSec = 5.0, ngSec = 5.0)
        assertTrue(u.dump(), !u.alignment.reliable && u.diffImage == null && u.wave != null)
    }
}
