package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.ChannelSource

sealed class RegisterResult {
    class Ok(val golden: Golden) : RegisterResult()
    class Rejected(val reason: String) : RegisterResult() { override fun toString() = "Rejected($reason)" }
}

/** NG（本文件）时间 → 参照（锚点）时间：[Alignment.toNg] 的近似逆（漂移很小，迭代一次足够）。 */
private fun Alignment.toRef(ngSec: Double): Double {
    val guess = ngSec - delaySec
    return ngSec - (toNg(guess) - guess)
}

/**
 * 登记一个金样（总是整段文件，忽略选区：金样代表一次完整的正常录音）。
 * 没有锚点：本文件成为锚点，整段做 [fingerprint]。
 * 有锚点：采样率必须相同、包络必须能对齐；时频格在锚点网格列时间对应的本文件时刻计算，
 * 平均谱与波形指标在锚点分区换算到本文件的时间段上计算，波形的断续 / 脉冲时间换回锚点时间轴。
 */
fun registerGolden(
    anchor: Golden?, src: ChannelSource, rate: Int, frames: Long, channel: Int,
    fileName: String, id: String, now: Long, checkCancel: () -> Unit = {},
): RegisterResult {
    val env = envelopeDb(src, 0, frames, rate, checkCancel = checkCancel)
    val dur = frames.toDouble() / rate
    if (anchor == null) {
        val fp = fingerprint(src, rate, 0, frames, checkCancel = checkCancel)
        return RegisterResult.Ok(Golden(id, fileName, now, rate, channel, FP_GRID_N, FEATURE_VERSION, dur, 0.0, env, fp))
    }
    if (rate != anchor.rate) return RegisterResult.Rejected("采样率与第一个金样（${"%.1f".format(anchor.rate / 1000.0)} kHz）不同，未登记")
    if (channel != anchor.channel) return RegisterResult.Rejected("声道与第一个金样（声道 ${anchor.channel + 1}）不同，未登记")
    val ap = anchor.fp.partition
    val al = alignEnvelopes(anchor.anchorEnvelope(), ap.active, env, checkCancel = checkCancel)
    if (!al.reliable) return RegisterResult.Rejected("无法与第一个金样对齐，未登记")

    val ag = anchor.fp.grid
    val sampleTimes = DoubleArray(ag.cols) { al.toNg(ag.colTimesSec[it]) }
    val grid = tfGrid(src, rate, frames, sampleTimes, ag.bandEdgesHz, FP_GRID_N, refTimesSec = ag.colTimesSec, checkCancel = checkCancel)
    fun mapToMe(l: List<TimeRange>) = l.map { TimeRange(al.toNg(it.startSec), al.toNg(it.endSec)) }.clipTo(0.0, dur)
    val act = mapToMe(ap.active); val noi = mapToMe(ap.noise)
    val activeSpec = regionSpectrum(src, rate, frames, act, checkCancel = checkCancel)
    val noiseSpec = regionSpectrum(src, rate, frames, guardNoise(noi), checkCancel = checkCancel)
    // 断续阈值用本文件自己的底噪（各次录音底噪可能不同）
    val w = waveStats(src, rate, 0, frames, act, partition(env).floorDb, checkCancel)
    val s0 = anchor.fp.startSec
    val wave = WaveStats(w.rmsDb, w.peakDb, w.clipCount,
        w.dropouts.map { TimeRange(al.toRef(it.startSec) - s0, al.toRef(it.endSec) - s0) }, w.impulses.map { al.toRef(it) - s0 })
    val fp = Fingerprint(anchor.fp.rate, anchor.fp.startSec, anchor.fp.endSec, ap, grid, activeSpec, noiseSpec, wave)
    return RegisterResult.Ok(Golden(id, fileName, now, rate, channel, FP_GRID_N, FEATURE_VERSION, dur, al.delaySec, env, fp))
}
