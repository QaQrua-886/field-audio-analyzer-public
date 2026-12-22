package com.fieldaudio.analyzer.ui

import com.fieldaudio.analyzer.compare.*
import com.fieldaudio.analyzer.dsp.ChannelSource
import com.fieldaudio.analyzer.library.*
import java.util.Random
import kotlin.math.*

data class GuideChannel(val side: String, val hz: Int, val band: String, val report: CompareReport, val match: MatchResult)

/** 仅在引导页的后台任务中使用。合成单声道，无需访问正式项目、文件列表或样本库。 */
fun guideDemo(checkCancel: () -> Unit = {}): List<GuideChannel> {
    val rate = 24000
    val frames = 5L * rate
    val k = ln(10000.0 / 50) / 3
    fun signal(seed: Long, hz: Int): ChannelSource {
        val random = Random(seed)
        val samples = FloatArray(frames.toInt()) { i ->
            val t = i.toDouble() / rate
            val sweep = if (t in 1.0..4.0) 0.45 * sin(2 * PI * 50 * expm1(k * (t - 1)) / k) else 0.0
            (sweep + random.nextGaussian() * 0.00025 + 0.008 * sin(2 * PI * hz * t)).toFloat()
        }
        return ChannelSource { start, count, out ->
            val n = minOf(count, samples.size - start.toInt()).coerceAtLeast(0)
            if (n > 0) samples.copyInto(out, 0, start.toInt(), start.toInt() + n)
            n
        }
    }
    val ok = registerGolden(null, signal(1, 0), rate, frames, 0, "OK.wav", "demo", 0L, checkCancel) as RegisterResult.Ok
    val ref = goldenReference(listOf(ok.golden))
    fun analyze(seed: Long, hz: Int) = compare(ref, null, rate, frames, signal(seed, hz), rate, frames,
        Sensitivity.MID, checkCancel = checkCancel)

    // 参考样本与待测样本使用不同的随机底噪，避免把查询本身拿来匹配。
    val cases = listOf("低频" to 50, "高频" to 6000)
    val library = cases.mapIndexed { i, (band, hz) ->
        val r = analyze(2L + i, hz)
        LibSample("demo-" + i, setOf(band), defectFeatures(r), LIB_FEATURE_VERSION, band,
            pattern(checkNotNull(r.diffImage)), "参考_" + hz + ".wav")
    }
    return cases.mapIndexed { i, (band, hz) ->
        val r = analyze(4L + i, hz)
        GuideChannel(if (i == 0) "L" else "R", hz, band, r, checkNotNull(matchReport(r, library)))
    }
}
