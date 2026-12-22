package com.fieldaudio.analyzer.compare

/** 底噪电平与有效信号 / 底噪分段（时间相对包络起点）。 */
data class Partition(val floorDb: Float, val active: List<TimeRange>, val noise: List<TimeRange>)

/**
 * 底噪 = 非静音帧包络的第 1 百分位；高于底噪 [marginDb] 的帧为有效信号；
 * 间隔短于 [mergeGapSec] 的有效段合并，短于 [minActiveSec] 的丢弃；其余为底噪段。
 */
fun partition(
    envDb: FloatArray, hopSec: Double = ENV_HOP_SEC, marginDb: Float = 10f,
    mergeGapSec: Double = 0.1, minActiveSec: Double = 0.05,
): Partition {
    if (envDb.isEmpty()) return Partition(ENV_FLOOR_DB, emptyList(), emptyList())
    // 第 1 百分位（不算数字静音帧）：有效信号占满 90% 以上时第 10 百分位会落在信号上。
    // 只有信号和数字静音（合成文件）时非静音帧全是信号、分不出有效段 → 以静音为底噪
    val live = envDb.filter { it > ENV_FLOOR_DB }.sorted()
    val liveFloor = if (live.isEmpty()) ENV_FLOOR_DB else live[(live.size * 0.01).toInt().coerceAtMost(live.size - 1)]
    val first = segment(envDb, hopSec, liveFloor, marginDb, mergeGapSec, minActiveSec)
    return if (first.active.isEmpty() && live.size < envDb.size && liveFloor > ENV_FLOOR_DB)
        segment(envDb, hopSec, ENV_FLOOR_DB, marginDb, mergeGapSec, minActiveSec) else first
}

private fun segment(envDb: FloatArray, hopSec: Double, floor: Float, marginDb: Float, mergeGapSec: Double, minActiveSec: Double): Partition {
    val total = envDb.size * hopSec
    val th = floor + marginDb
    val raw = ArrayList<TimeRange>()
    var s = -1
    for (i in envDb.indices) {
        val on = envDb[i] > th && envDb[i] > ENV_FLOOR_DB
        if (on && s < 0) s = i
        if (!on && s >= 0) { raw += TimeRange(s * hopSec, i * hopSec); s = -1 }
    }
    if (s >= 0) raw += TimeRange(s * hopSec, total)
    val merged = ArrayList<TimeRange>()
    for (r in raw) {
        val last = merged.lastOrNull()
        if (last != null && r.startSec - last.endSec < mergeGapSec) merged[merged.size - 1] = TimeRange(last.startSec, r.endSec)
        else merged += r
    }
    val active = merged.filter { it.length >= minActiveSec }
    // 底噪段 = 所有高于阈值的段（包括太短、不算有效段的咔嗒）之外的部分：短促杂音不能混进底噪谱
    val noise = ArrayList<TimeRange>()
    var t = 0.0
    for (a in merged) { if (a.startSec > t) noise += TimeRange(t, a.startSec); t = a.endSec }
    if (t < total) noise += TimeRange(t, total)
    return Partition(floor, active, noise)
}