package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.compare.Reference
import com.fieldaudio.analyzer.compare.RegisterResult
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.compare
import com.fieldaudio.analyzer.compare.fingerprint
import com.fieldaudio.analyzer.compare.goldenReference
import com.fieldaudio.analyzer.compare.registerGolden
import com.fieldaudio.analyzer.compare.singleReference
import com.fieldaudio.analyzer.library.LibraryStore
import com.fieldaudio.analyzer.library.MatchResult
import com.fieldaudio.analyzer.library.matchReport
import com.fieldaudio.analyzer.project.ProjectStore

const val MULTI_CHANNEL_NOTE = "多声道文件，只分析第 1 声道"
const val BASELINE_MULTI_CHANNEL_NOTE = "临时基准是多声道文件，只用第 1 声道"

/** 对比参照：金样组，或一个临时基准文件（文件要在分析期间保持打开）。 */
sealed class Ref {
    abstract val ref: Reference
    class Goldens(override val ref: Reference, val members: Int) : Ref()
    class Baseline(val input: WavInput, override val ref: Reference) : Ref()
}

/** 项目的金样组；没有可用金样 → null。 */
fun goldenRef(store: ProjectStore, pid: String): Ref.Goldens? {
    val gs = store.loadGoldens(pid).takeIf { it.isNotEmpty() } ?: return null
    val r = goldenReference(gs)
    return Ref.Goldens(r, r.members)
}

/** 临时基准：整文件指纹（同手机 startCompare）。 */
fun baselineRef(w: WavInput, checkCancel: () -> Unit = {}): Ref.Baseline =
    Ref.Baseline(w, singleReference(fingerprint(w.src, w.rate, 0, w.frames, totalFrames = w.frames, checkCancel = checkCancel)))

/** 登记金样：锚点 = 第一个金样；Ok 时写入项目。 */
fun registerToProject(store: ProjectStore, pid: String, w: WavInput, now: Long, id: String, checkCancel: () -> Unit = {}): RegisterResult {
    val anchor = store.loadGoldens(pid).firstOrNull()
    val r = registerGolden(anchor, w.src, w.rate, w.frames, 0, w.name, id, now, checkCancel)
    if (r is RegisterResult.Ok) store.addGolden(pid, r.golden)
    return r
}

/** 分析一个 NG 文件（参数组合同手机 startCompare / startGoldenCompare）。 */
fun analyze(ref: Ref, ng: WavInput, sens: Sensitivity, onProgress: (Float) -> Unit = {}, checkCancel: () -> Unit = {}): CompareReport {
    val rep = when (ref) {
        is Ref.Baseline -> compare(ref.ref, ref.input.src, ref.input.rate, ref.input.frames, ng.src, ng.rate, ng.frames, sens, onProgress, checkCancel)
        is Ref.Goldens -> {
            val rate = ref.ref.fp.rate
            compare(ref.ref, null, rate, Math.round(ref.ref.fp.endSec * rate), ng.src, ng.rate, ng.frames, sens, onProgress, checkCancel)
        }
    }
    val notes = listOfNotNull(MULTI_CHANNEL_NOTE.takeIf { ng.channels > 1 },
        BASELINE_MULTI_CHANNEL_NOTE.takeIf { ref is Ref.Baseline && ref.input.channels > 1 })
    return if (notes.isEmpty()) rep else rep.copy(notes = rep.notes + notes)
}

/** 按项目缺陷库匹配；没有项目 → null。 */
fun matchFor(lib: LibraryStore, pid: String?, rep: CompareReport): MatchResult? =
    pid?.let { matchReport(rep, lib.matchable(it)) }
