package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.*

/** 项目分界只影响现场解释，不改变持久化的 39 维指纹。 */
data class DiagnosticBands(val start: Int = 20, val mid: Int = 250, val high: Int = 4000, val end: Int = 20000) {
    val edges get() = listOf(start, mid, high, end)
    init {
        require(start >= 20 && start < mid && mid < high && high < end && end <= 20000) {
            "请按升序填写 20 到 20000 Hz 内的四个整数"
        }
    }
}

data class Check(val band: String, val evidence: String, val action: String)
data class Diagnosis(val checks: List<Check>, val caution: List<String>) {
    val text get() = (checks.map { it.band + " · " + it.evidence + "\n" + it.action } + caution).joinToString("\n")
}

fun MatchResult.ambiguous() = guesses.size >= 2 && guesses[0].similarity - guesses[1].similarity < 10

/** 频段来自本次比较的证据。标签只作为样本参考，避免用单条录音断言硬件故障。 */
fun diagnose(report: CompareReport, match: MatchResult?, bands: DiagnosticBands = DiagnosticBands()): Diagnosis {
    val flags = mutableListOf<String>()
    val checks = mutableListOf<Check>()
    val first = match?.guesses?.firstOrNull()
    if (!report.alignment.reliable) flags += "未可靠对齐。仅参考统计差异，请用同一测试信号复测。"
    if (match?.ambiguous() == true) flags += "候选接近，请补录样本并人工复核。"
    if (first?.fewSamples == true) flags += "同类样本不足 3 条，相似度仅供参考。"
    if (match?.unknown == true) flags += "没有足够相似的样本，请核实后再标注。"
    val changed = report.conclusion.verdict in listOf(Verdict.DIFFERENT, Verdict.MINOR)
    if (first != null && (first.typeId == OK_TYPE) == changed && report.conclusion.verdict != Verdict.NONE)
        flags += "样本标签与实测结论冲突，请复测，暂不判定故障类型。"
    if (!changed) {
        val msg = if (report.conclusion.verdict == Verdict.NONE) "没有可比数据，请检查基准和录音范围。"
            else "未发现明显差异。保留当前工况，必要时重复测量。"
        return Diagnosis(emptyList(), listOf(msg) + flags)
    }
    val evidence = report.findings.filter { it.freq != null && it.deltaDb.isFinite() &&
        (it.source == Source.FFT || it.source == Source.TF && report.alignment.reliable) }
    val edges = bands.edges
    val names = listOf("低频", "中频", "高频")
    val actions = listOf(
        "核对减震垫充气指示及隔振状态，排查台面振动、风机和环境低频声。对照空工位底噪，按设备规范恢复隔振后复测。",
        "排查声学泄漏。检查仿真耳与工装贴合、密封圈和压合位置，重新装夹同一只 OK 样品后复测。",
        "排查电信号干扰。核对线缆屏蔽和走线、麦克风供电状态，按设备规程用已知正常的仿真耳或麦克风链路逐项对照。"
    )
    val hits = arrayOfNulls<Finding>(3)
    var wide: Finding? = null
    for (f in evidence) {
        val (lo, hi) = f.freq!!
        if (hi < bands.start || lo > bands.end) continue
        if (lo < bands.mid && hi >= bands.high) {
            if (wide == null || f.score > wide.score) wide = f
            continue
        }
        val center = kotlin.math.sqrt(lo * hi)
        if (center < bands.start || center > bands.end) continue
        val i = if (center < bands.mid) 0 else if (center < bands.high) 1 else 2
        val prior = hits[i]
        if (prior == null || f.score > prior.score) hits[i] = f
    }
    report.findings.firstOrNull { it.kind == Kind.CLIP || it.kind == Kind.DROPOUT }?.let {
        checks += Check("采集链路", it.text, "先核对量程、增益和连接，排除削波或中断后重新录音。")
    }
    wide?.let { checks += Check("宽带变化", it.text, "先核对录音增益、测试信号和背景噪声是否与金样一致，再逐项排查。") }
    for (i in hits.indices.sortedByDescending { hits[it]?.score ?: -1f }) {
        val hit = hits[i] ?: continue
        val mains = i == 0 && evidence.any { f ->
            f.kind == Kind.NEW_PEAK && listOf(50.0, 60.0).any { it >= f.freq!!.first - 3 && it <= f.freq.second + 3 }
        }
        val action = if (mains) "先核查工频耦合、电源线走线和邻近电机，逐项对照空工位底噪。若仍有宽带低频振动，再核对减震垫充气指示。" else actions[i]
        checks += Check(names[i] + " " + edges[i] + "–" + edges[i+1] + " Hz", hit.text, action)
    }
    if (checks.isEmpty()) flags += "当前证据不足以定位到单一频段，请核对录音电平、瞬态干扰和项目分界。"
    else flags += "以上是排查方向。每次只改变一项条件，再测同一 OK 样品确认。"
    return Diagnosis(checks, flags)
}
