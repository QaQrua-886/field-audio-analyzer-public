package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.compare.RegisterResult
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.Verdict
import com.fieldaudio.analyzer.library.NewSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnalyzerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun ws() = Workspace(tmp.newFolder())

    private fun register(ws: Workspace, pid: String, vararg seeds: Long) = seeds.map { s ->
        openWav(wav(tmp.root, "ok$s.wav", sig = signal(s))).use { registerToProject(ws.projects, pid, it, s, "g$s") }
    }

    @Test fun goldenGroupAnalysis() {
        val ws = ws(); val p = ws.projects.create("P")
        assertTrue(register(ws, p.id, 1, 2, 3).all { it is RegisterResult.Ok })
        val ref = goldenRef(ws.projects, p.id)!!
        assertEquals(3, ref.members)
        val ng = openWav(wav(tmp.root, "ng.wav", sig = signal(10, noiseDb = -50.0))).use { analyze(ref, it, Sensitivity.MID) }
        assertEquals(Verdict.DIFFERENT, ng.conclusion.verdict)
        val ok = openWav(wav(tmp.root, "ok9.wav", sig = signal(9))).use { analyze(ref, it, Sensitivity.MID) }
        assertTrue("${ok.conclusion.verdict}", ok.conclusion.verdict == Verdict.SAME || ok.conclusion.verdict == Verdict.MINOR)
    }

    @Test fun noGoldensGivesNull() {
        val ws = ws(); val p = ws.projects.create("P")
        assertNull(goldenRef(ws.projects, p.id))
    }

    @Test fun baselineAnalysis() {
        openWav(wav(tmp.root, "base.wav", sig = signal(1))).use { b ->
            val rep = openWav(wav(tmp.root, "hum.wav", sig = signal(5, humDb = -40.0))).use { analyze(baselineRef(b), it, Sensitivity.MID) }
            assertTrue(rep.findings.isNotEmpty())
        }
    }

    @Test fun differentRateStillAnalyzes() {
        val ws = ws(); val p = ws.projects.create("P")
        register(ws, p.id, 1)
        val rep = openWav(wav(tmp.root, "ng441.wav", rate = 44100, sig = signal(4, noiseDb = -50.0))).use { analyze(goldenRef(ws.projects, p.id)!!, it, Sensitivity.MID) }
        assertNotNull(rep.conclusion)
    }

    @Test fun registerRejectsDifferentRate() {
        val ws = ws(); val p = ws.projects.create("P")
        register(ws, p.id, 1)
        val r = openWav(wav(tmp.root, "ok441.wav", rate = 44100, sig = signal(2))).use { registerToProject(ws.projects, p.id, it, 2, "g2") }
        assertTrue(r is RegisterResult.Rejected)
        assertEquals(1, ws.projects.list().single().goldens.size)
    }

    @Test fun matchAfterLabel() {
        val ws = ws(); val p = ws.projects.create("P")
        openWav(wav(tmp.root, "base.wav", sig = signal(1))).use { b ->
            val ref = baselineRef(b)
            val noise = ws.library.createType(p.id, "底噪大"); val hum = ws.library.createType(p.id, "嗡声")
            fun rep(name: String, sig: (Double) -> Double) = openWav(wav(tmp.root, name, sig = sig)).use { analyze(ref, it, Sensitivity.MID) }
            for (i in 0 until 2) {
                ws.library.addSample(p.id, NewSample(setOf(noise.id), "", "n$i", "base", 48000, null, rep("n$i.wav", signal(20L + i, noiseDb = -50.0))), "n$i", i.toLong())
                ws.library.addSample(p.id, NewSample(setOf(hum.id), "", "h$i", "base", 48000, null, rep("h$i.wav", signal(30L + i, humDb = -40.0))), "h$i", i.toLong())
            }
            assertEquals(noise.id, matchFor(ws.library, p.id, rep("n9.wav", signal(29, noiseDb = -50.0)))!!.guesses.first().typeId)
            val h = rep("h9.wav", signal(39, humDb = -40.0))
            assertEquals(hum.id, matchFor(ws.library, p.id, h)!!.guesses.first().typeId)
            assertNull(matchFor(ws.library, null, h))
        }
    }
}
