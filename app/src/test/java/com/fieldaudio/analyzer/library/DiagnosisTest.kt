package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.*
import org.junit.Assert.*
import org.junit.Test

class DiagnosisTest {
    private fun recording(hz: Double, seed: Long) = synthReport({ r ->
        val clean = sum(noise(seed, -70.0), delayed(r, 0.12, sweep(r, 1.0, 6.0)))
        if (hz == 0.0) clean else sum(clean, tone(r, hz, -40.0))
    })

    @Test fun oneShotThreeBandsAndOkWithDifferentNoise() {
        val classes = mapOf("ok" to 0.0, "low" to 80.0, "mid" to 1200.0, "high" to 8200.0)
        val samples = classes.map { (id, hz) -> LibSample(id, setOf(id), defectFeatures(recording(hz, 9)), 1, "") }
        for ((id, hz) in classes) {
            val r = recording(hz, 18)
            val m = matchDefects(defectFeatures(r), samples)!!
            assertEquals(m.toString(), id, m.guesses.firstOrNull()?.typeId)
            val message = diagnose(r, m).text
            val expected = mapOf("ok" to "未发现", "low" to "减震垫", "mid" to "密封", "high" to "麦克风")
            assertTrue(message, message.contains(expected.getValue(id)))
        }
    }

    @Test fun projectBoundariesChangeTriageAndPersist() {
        val r = recording(1200.0, 9)
        val bands = DiagnosticBands(20, 1600, 4500, 18000)
        assertTrue(diagnose(r, null, bands).text.contains("低频"))
        assertThrows(IllegalArgumentException::class.java) { DiagnosticBands(20, 900, 500, 18000) }
        val dir = java.nio.file.Files.createTempDirectory("bands").toFile()
        try {
            val store = com.fieldaudio.analyzer.project.ProjectStore(dir)
            val p = store.create("A")
            store.setBands(p.id, bands)
            assertEquals(bands, store.list().single().bands)
        } finally { dir.deleteRecursively() }
    }

    @Test fun closeCandidatesRequireReview() {
        val r = recording(1200.0, 10)
        val q = defectFeatures(r)
        val samples = listOf("a", "b").map { LibSample(it, setOf(it), q, 1, "") }
        assertTrue(diagnose(r, matchDefects(q, samples)).text.contains("候选接近"))
    }
}
