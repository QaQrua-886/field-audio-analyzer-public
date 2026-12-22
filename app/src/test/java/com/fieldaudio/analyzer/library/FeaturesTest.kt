package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.compare.FnSource
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.compare
import com.fieldaudio.analyzer.compare.delayed
import com.fieldaudio.analyzer.compare.fingerprint
import com.fieldaudio.analyzer.compare.noise
import com.fieldaudio.analyzer.compare.singleReference
import com.fieldaudio.analyzer.compare.sum
import com.fieldaudio.analyzer.compare.sweep
import com.fieldaudio.analyzer.compare.tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.math.sqrt

/** 合成对比：参照 = 1 s 底噪 + 6 s 扫频 + 3 s 底噪。 */
fun synthReport(
    ng: (Int) -> (Long) -> Float, refRate: Int = 48000, ngRate: Int = 48000,
    sens: Sensitivity = Sensitivity.MID, ref: ((Int) -> (Long) -> Float)? = null,
): CompareReport {
    val refF = ref?.invoke(refRate) ?: sum(noise(1, -70.0), sweep(refRate, 1.0, 6.0))
    val rf = 10L * refRate; val nf = 10L * ngRate
    val src = FnSource(rf, refF)
    return compare(singleReference(fingerprint(src, refRate, 0, rf)), src, refRate, rf, FnSource(nf, ng(ngRate)), ngRate, nf, sens)
}

fun noiseRise(seed: Long): (Int) -> (Long) -> Float = { r -> sum(noise(seed, -50.0), delayed(r, 0.12, sweep(r, 1.0, 6.0))) }
fun hum(seed: Long): (Int) -> (Long) -> Float = { r -> sum(noise(seed, -70.0), delayed(r, 0.12, sweep(r, 1.0, 6.0)), tone(r, 50.0, -40.0)) }

/** 两个向量在都非 NaN 的维上的 RMS 差。 */
fun rmsDiff(a: FloatArray, b: FloatArray): Double {
    var s = 0.0; var n = 0
    for (i in a.indices) if (!a[i].isNaN() && !b[i].isNaN()) { s += (a[i] - b[i]).toDouble().let { it * it }; n++ }
    return sqrt(s / n)
}

class FeaturesTest {
    private val mapDims = MAP_POS_START until MAP_POS_START + 12

    @Test fun shape() {
        assertEquals(FEATURE_NAMES.size, FEATURE_FLOOR.size)
        assertEquals(FEATURE_NAMES.size, defectFeatures(synthReport(noiseRise(9))).size)
        assertEquals(10, LIB_BANDS.size)
    }

    @Test fun stableAcrossNoiseSeeds() {
        val a = defectFeatures(synthReport(noiseRise(9))); val b = defectFeatures(synthReport(noiseRise(19)))
        assertTrue("rms=${rmsDiff(a, b)}", rmsDiff(a, b) < 1.5)
    }

    @Test fun sensitivityIndependent() {
        val a = defectFeatures(synthReport(noiseRise(9), sens = Sensitivity.LOW))
        val b = defectFeatures(synthReport(noiseRise(9), sens = Sensitivity.HIGH))
        for (i in a.indices) assertTrue("dim $i: ${a[i]} vs ${b[i]}", a[i] == b[i] || (a[i].isNaN() && b[i].isNaN()))
    }

    @Test fun humShowsPeak() {
        val f = defectFeatures(synthReport(hum(9)))
        assertTrue("peak=${f[PEAK_DB]}", f[PEAK_DB] >= 20f)
        assertEquals(ln(50.0) / ln(2.0), f[PEAK_LOG2HZ].toDouble(), 0.1)
    }

    @Test fun unalignedHasMissingMapDims() {
        val f = defectFeatures(synthReport({ _ -> noise(2, -40.0) }, ref = { _ -> noise(1, -40.0) }))
        assertTrue(mapDims.all { f[it].isNaN() })
        assertTrue((NOISE_BANDS_START until NOISE_BANDS_START + 10).any { !f[it].isNaN() })
    }

    @Test fun rateChangeKeepsFeaturesClose() {
        val a = defectFeatures(synthReport(noiseRise(9), ngRate = 44100))
        val b = defectFeatures(synthReport(noiseRise(9)))
        assertTrue(a[NOISE_BANDS_START + 9].isNaN() && !b[NOISE_BANDS_START + 9].isNaN())
        assertTrue("rms=${rmsDiff(a, b)}", rmsDiff(a, b) < 2.0)
    }
}
