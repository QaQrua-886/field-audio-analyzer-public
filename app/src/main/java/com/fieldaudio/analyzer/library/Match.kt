package com.fieldaudio.analyzer.library

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 固定的"OK（无缺陷）"类型 ID。 */
const val OK_TYPE = "ok"

/** 相似度低于此值（%）不算像：最像的类型也低于它 → "未见过的问题类型"；其余候选低于它不列出。 */
const val MIN_SIMILARITY = 30
/** 与 [MIN_SIMILARITY] 对应的距离（标准化单位，RMS）：100·exp(−d²/2) = 30 → d ≈ 1.55。 */
val UNKNOWN_DIST = sqrt(2 * ln(100.0 / MIN_SIMILARITY)).toFloat()
/** 两个向量共同有值的维少于此数时不可比。 */
private const val MIN_COMMON_DIMS = 5
/** 某类样本少于此数时注明"样本少，仅供参考"。 */
const val FEW_SAMPLES = 3

/** 一条可参与匹配的样本。 */
class LibSample(val id: String, val labels: Set<String>, val features: FloatArray, val featureVersion: Int, val summary: String,
                val image: ImagePattern? = null, val fileName: String? = null)

/** 一个可能的类型：相似度 0–100，参考样本 ID，该类样本是否太少。 */
data class TypeGuess(val typeId: String, val similarity: Int, val refs: List<String>, val fewSamples: Boolean)

/** 匹配结果。closestDiffs = 与最近样本差别最大的 3 维（名称, 标准化差，正 = 本次更大）。 */
data class MatchResult(val guesses: List<TypeGuess>, val unknown: Boolean, val statsOnly: Boolean, val closestDiffs: List<Pair<String, Float>>, val image: ImageMatch? = null)

/**
 * 在缺陷库里找与 [query] 最像的样本（kNN）。只用特征版本 = [LIB_FEATURE_VERSION] 的样本；没有可用样本返回 null。
 * 每维按库内标准差缩放，突出有效段和底噪段的局部异常，并对明显不同的谱峰和异常位置加罚。
 * 每个类型的距离 = 最近 k 个里该类型的最近距离；相似度 = 100·exp(−d²/2)。
 */
fun matchDefects(query: FloatArray, samples: List<LibSample>, k: Int = 5): MatchResult? {
    require(query.size == FEATURE_NAMES.size && k > 0)
    val use = samples.filter { it.featureVersion == LIB_FEATURE_VERSION && it.features.size == query.size && it.labels.isNotEmpty() }
    if (use.isEmpty()) return null
    val n = query.size
    val std = FloatArray(n)
    for (i in 0 until n) {
        val v = use.map { it.features[i] }.filter { it.isFinite() }
        if (v.isEmpty()) { std[i] = FEATURE_FLOOR[i]; continue }
        val m = v.average()
        std[i] = maxOf(FEATURE_FLOOR[i], sqrt(v.sumOf { (it - m) * (it - m) } / v.size).toFloat())
    }
    fun dist(s: LibSample): Float? {
        // 只有少量样本时，全谱平均容易稀释单个异常频带。以共同观测的显著差异
        // 加权，并单独比较两者的异常分布。整体增益变化仍由原有电平维度计入。
        var acc = 0.0; var weights = 0.0; var m = 0
        var disagreement = 0.0; var energy = 0.0
        for (i in 0 until n) {
            val a = query[i]; val b = s.features[i]
            if (!a.isFinite() || !b.isFinite()) continue
            val band = i < PEAK_DB
            val weight = if (band) 1.0 + (maxOf(abs(a), abs(b)) / 6.0).coerceAtMost(3.0) else 1.0
            val d = (a - b) / std[i]
            acc += weight * d * d; weights += weight; m++
            if (band) {
                fun excess(v: Float) = (v - v.coerceIn(-4f, 4f)).toDouble()
                val x = excess(a); val y = excess(b)
                disagreement += (x - y) * (x - y)
                energy += x * x + y * y
            }
        }
        if (m < MIN_COMMON_DIMS) return null
        val shape = if (energy >= 36.0 && use.size > 1) disagreement / energy else 0.0
        val peaks = query[PEAK_LOG2HZ] - s.features[PEAK_LOG2HZ]
        val tone = if (peaks.isFinite() && minOf(query[PEAK_DB], s.features[PEAK_DB]) >= 10f)
            (abs(peaks.toDouble()) - 0.1).coerceIn(0.0, 1.0) else 0.0
        return sqrt(acc / weights + 1.6 * shape + 0.8 * tone * tone).toFloat()
    }
    val near = use.mapNotNull { s -> dist(s)?.let { s to it } }.sortedBy { it.second }.take(k)
    val statsOnly = (MAP_POS_START..MAP_IMPULSIVE).all { query[it].isNaN() }
    if (near.isEmpty()) return MatchResult(emptyList(), true, statsOnly, emptyList())
    val nearest = near.first().first
    val diffs = (0 until n).filter { !query[it].isNaN() && !nearest.features[it].isNaN() }
        .map { FEATURE_NAMES[it] to (query[it] - nearest.features[it]) / std[it] }
        .sortedByDescending { abs(it.second) }.take(3)
    if (near.first().second > UNKNOWN_DIST) return MatchResult(emptyList(), true, statsOnly, diffs)
    val countByType = use.flatMap { it.labels }.groupingBy { it }.eachCount()
    val guesses = near.flatMap { (s, d) -> s.labels.map { it to (s to d) } }
        .groupBy({ it.first }, { it.second })
        .map { (type, list) ->
            val d = list.minOf { it.second }
            TypeGuess(type, (100 * exp(-d.toDouble() * d / 2)).roundToInt(), list.map { it.first.id }, (countByType[type] ?: 0) < FEW_SAMPLES)
        }
        .filter { it.similarity >= MIN_SIMILARITY }
        .sortedByDescending { it.similarity }.take(3)
    return MatchResult(guesses, false, statsOnly, diffs)
}
