package com.fieldaudio.analyzer.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fieldaudio.analyzer.ui.GuideState
import com.fieldaudio.analyzer.audio.MonoPart
import com.fieldaudio.analyzer.dsp.SpectrumHolds
import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.compare.RegisterResult
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.library.DefectType
import com.fieldaudio.analyzer.library.LibraryStore
import com.fieldaudio.analyzer.library.MatchResult
import com.fieldaudio.analyzer.library.NewSample
import com.fieldaudio.analyzer.library.SampleRecord
import com.fieldaudio.analyzer.library.matchReport
import com.fieldaudio.analyzer.project.ArchiveContent
import com.fieldaudio.analyzer.project.ImportMode
import com.fieldaudio.analyzer.project.Project
import com.fieldaudio.analyzer.project.exportProject as exportProjectTo
import com.fieldaudio.analyzer.project.import as importInto
import com.fieldaudio.analyzer.project.readArchive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.coroutines.coroutineContext

enum class RefMode { GOLDEN, BASELINE }

enum class ItemState(val label: String) { QUEUED("待分析"), RUNNING("分析中"), DONE("完成"), FAILED("失败"), CANCELLED("已取消") }

/** 文件列表里的一个 NG 文件。所有字段只在主线程上写。 */
class AnalysisItem(val file: File, val source: File = file, val name: String = file.name, val side: Int? = null) {
    internal var preparing by mutableStateOf(false)
    internal var importError: String? = null
    internal fun release() { if (side != null) file.delete() }
    var state by mutableStateOf(ItemState.QUEUED)
    var report by mutableStateOf<CompareReport?>(null)
    var match by mutableStateOf<MatchResult?>(null)
    var matchReady by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var channels by mutableStateOf(1)
    var rate by mutableStateOf(0)
    /** 分析时的参照说明（存进缺陷库样本的 baseName）。 */
    var baseName by mutableStateOf("")
    /** 勾选（批量加入缺陷库用）。 */
    var checked by mutableStateOf(false)
    /** 分析时用的灵敏度（"重要 N 条"按它算）。 */
    var sensitivity: Sensitivity? = null
        internal set
    /** 分析时的项目（null = 无项目）；切换项目后旧结果作废。 */
    var projectId: String? = null
        internal set
    private var matchGen = 0

    /** 回到"待分析"，清掉结果。 */
    internal fun reset() { state = ItemState.QUEUED; report = null; match = null; error = null; projectId = null; sensitivity = null; beginMatch() }

    internal fun beginMatch(): Int { matchReady = false; return ++matchGen }
    internal fun finishMatch(gen: Int, m: MatchResult?) { if (gen == matchGen) { match = m; matchReady = true } }
}

/**
 * 电脑版界面状态。写操作在 [io] 上做、计算在 [work] 上做，结果回到 [scope]（界面线程）写状态。
 * 当前项目记在数据目录（[Workspace.root]）里的 last-project.txt，重开程序自动回到上次的项目。
 */
class DesktopState(
    private val ws: Workspace, private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO, private val work: CoroutineDispatcher = Dispatchers.Default,
    /** 打开 WAV（测试可替换以检查句柄是否都关了）。 */
    private val open: (File) -> WavInput = ::openWav,
) {
    var holds by mutableStateOf(SpectrumHolds())
    private val guideMarker = File(ws.root, "guide-seen")
    var guide by mutableStateOf(if (guideMarker.isFile) null else GuideState())
        private set
    fun startGuide() { guide = GuideState() }
    fun closeGuide() {
        guide = null
        scope.launch {
            val saved = withContext(io) { runCatching { ws.root.mkdirs(); guideMarker.writeText("1") }.isSuccess }
            if (!saved) notify("无法保存引导状态，下次启动将再次显示。")
        }
    }
    private val lastProjectFile = File(ws.root, "last-project.txt")

    var message by mutableStateOf<String?>(null)
        private set
    /** 每次提示 +1（同样的文字再提示一次也要重新计时）。 */
    var messageSeq by mutableStateOf(0)
        private set
    fun clearMessage() { message = null }
    private fun notify(m: String) { message = m; messageSeq++ }
    private fun err(t: Throwable) = t.message ?: t.javaClass.simpleName

    // ---------- 项目 ----------

    var projects by mutableStateOf<List<Project>>(emptyList())
        private set
    var currentProjectId by mutableStateOf<String?>(null)
        private set
    val currentProject: Project? get() = projects.firstOrNull { it.id == currentProjectId }
    private var globalSensitivity by mutableStateOf(Sensitivity.MID)
    val sensitivity: Sensitivity get() = currentProject?.sensitivity ?: globalSensitivity
    var pendingImport by mutableStateOf<ArchiveContent?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    init {
        scope.launch {
            val last = withContext(io) { runCatching { lastProjectFile.readText().trim() }.getOrNull() }
            refreshProjects()
            if (last != null && projects.any { it.id == last }) currentProjectId = last
            refreshLibrary()
        }
    }

    private suspend fun refreshProjects() { projects = withContext(io) { ws.projects.list() } }

    private fun storeOp(then: () -> Unit = {}, op: suspend () -> Unit) {
        scope.launch {
            try { withContext(io) { op() } } catch (c: CancellationException) { throw c } catch (t: Throwable) { notify("操作失败：" + err(t)) }
            refreshProjects(); refreshLibrary(); then()
        }
    }

    fun createProject(name: String) {
        val n = name.trim().take(com.fieldaudio.analyzer.project.PROJECT_NAME_MAX).ifEmpty { return }
        var id: String? = null
        storeOp(then = { id?.let { switchProject(it) } }) { id = ws.projects.create(n).id }
    }

    fun renameProject(id: String, name: String) {
        val n = name.trim().take(com.fieldaudio.analyzer.project.PROJECT_NAME_MAX).ifEmpty { return }
        storeOp { ws.projects.rename(id, n) }
    }

    fun deleteProject(id: String) {
        if (id == currentProjectId) switchProject(null)
        storeOp { ws.projects.delete(id) }
    }

    fun switchProject(id: String?) {
        if (id == currentProjectId) return
        // 参照、灵敏度、缺陷库都跟项目走：停掉正在跑的分析，旧结果作废，需要重新分析
        val hadResults = items.any { it.state != ItemState.QUEUED }
        cancel()
        items.forEach { it.reset() }
        if (hadResults) notify("已切换项目，文件需重新分析")
        currentProjectId = id
        chosenRefMode = null
        libraryTypes = emptyList(); librarySamples = emptyList()
        scope.launch {
            withContext(io) { runCatching { lastProjectFile.parentFile?.mkdirs(); lastProjectFile.writeText(id ?: "") } }
            refreshLibrary(); rematchAll()
        }
    }

    fun changeBands(bands: com.fieldaudio.analyzer.library.DiagnosticBands) {
        val id = currentProject?.id ?: return
        storeOp { ws.projects.setBands(id, bands) }
    }

    fun setSensitivity(s: Sensitivity) {
        val p = currentProject
        if (p == null) globalSensitivity = s else storeOp { ws.projects.setSensitivity(p.id, s) }
    }

    fun exportProject(target: File) {
        val p = currentProject ?: run { notify("先选择项目"); return }
        scope.launch {
            try {
                withContext(io) {
                    val tmp = File(target.parentFile, target.name + ".tmp")
                    try { tmp.outputStream().use { exportProjectTo(ws.projects, p.id, it) }; Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
                    finally { tmp.delete() }
                }
                notify("已导出到 ${target.absolutePath}")
            } catch (c: CancellationException) { throw c } catch (t: Throwable) { notify("导出失败：" + err(t)) }
        }
    }

    fun importProject(source: File) {
        scope.launch {
            try {
                val c = withContext(io) {
                    val dir = Files.createTempDirectory("faproj").toFile()
                    try { source.inputStream().use { readArchive(it, dir) } } catch (t: Throwable) { dir.deleteRecursively(); throw t }
                }
                if (projects.any { it.name == c.name }) pendingImport = c else finishImport(c, ImportMode.NEW)
            } catch (c: CancellationException) { throw c } catch (t: Throwable) { notify("导入失败：" + err(t)) }
        }
    }

    /** 同名冲突的选择；null = 取消。 */
    fun resolveImport(mode: ImportMode?) {
        val c = pendingImport ?: return
        pendingImport = null
        if (mode == null) { scope.launch { withContext(io) { c.dir.deleteRecursively() } }; return }
        scope.launch { finishImport(c, mode) }
    }

    private suspend fun finishImport(c: ArchiveContent, mode: ImportMode) {
        try {
            val p = withContext(io) { ws.projects.importInto(c, mode) }
            refreshProjects()
            if (p.id == currentProjectId) { refreshLibrary(); rematchAll() } else switchProject(p.id)
            notify("已导入项目「${p.name}」（${p.goldens.count { it.ok }} 个金样）")
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { notify("导入失败：" + err(t)) }
        finally { withContext(io) { c.dir.deleteRecursively() } }
    }

    // ---------- 金样与参照 ----------

    /** 逐个登记；被拒的原因汇总进提示。 */
    fun registerGoldens(files: List<File>) {
        val p = currentProject ?: run { notify("先新建项目"); return }
        if (busy) { notify("正在处理，请稍候"); return }
        busy = true
        scope.launch {
            val problems = ArrayList<String>(); var ok = 0
            try {
                for (f in files) {
                    try {
                        withContext(work) {
                            val ctx = coroutineContext
                            val parts = prepareWavs(f) { ctx.ensureActive() }
                            try {
                                for (part in parts) {
                                    ctx.ensureActive()
                                    open(part.file).use { w ->
                                        w.name = part.name
                                        val r = registerToProject(ws.projects, p.id, w, System.currentTimeMillis(),
                                            UUID.randomUUID().toString()) { ctx.ensureActive() }
                                        if (r is RegisterResult.Rejected) problems += part.name + "：" + r.reason
                                        else { ok++; if (w.channels > 1) problems += part.name + "：多声道，只用第 1 声道" }
                                    }
                                }
                            } finally { parts.filter { it.file != f }.forEach { it.file.delete() } }
                        }
                    } catch (c: CancellationException) { throw c } catch (t: Throwable) { problems += "${f.name}：${err(t)}" }
                }
            } finally {
                busy = false
                refreshProjects()
                notify((listOf("已登记 $ok 个金样到「${p.name}」") + problems).joinToString("\n"))
            }
        }
    }

    fun removeGolden(goldenId: String) {
        val p = currentProject ?: return
        storeOp { ws.projects.removeGolden(p.id, goldenId) }
    }

    private var chosenRefMode by mutableStateOf<RefMode?>(null)
    val goldenCount: Int get() = currentProject?.goldens?.count { it.ok } ?: 0
    /** 有可用金样默认金样组，否则临时基准；用户选的优先（选金样组但没有金样时仍是临时基准）。 */
    val refMode: RefMode get() = when {
        goldenCount == 0 -> RefMode.BASELINE
        else -> chosenRefMode ?: RefMode.GOLDEN
    }
    var baselineFile by mutableStateOf<File?>(null)
        private set

    fun chooseRefMode(m: RefMode) { chosenRefMode = m }
    fun chooseBaseline(f: File) { baselineFile = f; chosenRefMode = RefMode.BASELINE }

    // ---------- 分析 ----------

    var items by mutableStateOf<List<AnalysisItem>>(emptyList())
        private set
    var selected by mutableStateOf<AnalysisItem?>(null)
    /** 分析进度 0..1；null = 没有在分析。 */
    var progress by mutableStateOf<Float?>(null)
        private set
    private var job: Job? = null
    private var gen = 0

    private var preparation: Job? = null

    /** 先排入原文件占位，后台按顺序拆分。立即点开始分析也会等待这一批准备完。 */
    fun addFiles(files: List<File>) {
        val add = files.map { it.absoluteFile }.distinct().filter { f ->
            val known = items.filter { it.source == f }
            known.none { it.side == null } && known.size < 2
        }.map { AnalysisItem(it).apply { preparing = true } }
        if (add.isEmpty()) return
        items = items + add
        if (selected == null) selected = add.first()
        val previous = preparation
        preparation = scope.launch {
            previous?.join()
            for (item in add) {
                if (item !in items) continue
                val f = item.source
                var parts = emptyList<MonoPart>()
                try {
                    withContext(io) {
                        val ctx = coroutineContext
                        parts = prepareWavs(f) { ctx.ensureActive() }
                    }
                    if (item !in items || parts.size == 1) continue
                    val available = parts.mapIndexedNotNull { index, part ->
                        if (items.any { it.source == f && it.side == index }) null
                        else AnalysisItem(part.file, f, part.name, index).also { it.checked = item.checked }
                    }
                    items = items.flatMap { if (it === item) available else listOf(it) }
                    if (selected === item) selected = available.firstOrNull() ?: items.firstOrNull()
                } catch (c: CancellationException) { throw c }
                catch (t: Exception) {
                    item.importError = err(t); item.error = err(t); item.state = ItemState.FAILED
                } finally {
                    item.preparing = false
                    parts.filter { it.file != f && items.none { row -> row.file == it.file } }.forEach { it.file.delete() }
                }
            }
        }
    }

    fun removeItem(item: AnalysisItem) {
        items = items - item
        item.release()
        if (selected === item) selected = items.firstOrNull()
    }

    private fun compareDone() = items.filter { it.state == ItemState.DONE && it.report != null }

    /** 用当前参照（开始时取一次快照）依次分析所有文件；每个完成后算缺陷库匹配。 */
    fun analyzeAll() {
        cancel()
        if (items.isEmpty()) { notify("先添加要分析的 WAV 文件"); return }
        val mode = refMode; val p = currentProject; val base = baselineFile
        if (mode == RefMode.BASELINE && base == null) { notify("先选择临时基准文件（一个 OK 的 WAV）"); return }
        val pending = preparation
        val batch = items.map { it.source }.toSet()
        items.forEach { it.reset() }
        val sens = sensitivity
        val g = ++gen
        progress = 0f
        job = scope.launch {
            pending?.join()
            val targets = items.filter { it.source in batch && !it.preparing }
            val baseInputs = mutableListOf<WavInput>()
            var baseParts = emptyList<MonoPart>()
            var noRef = false
            try {
                val refs = try {
                    withContext(work) {
                        val ctx = coroutineContext
                        if (mode == RefMode.GOLDEN) listOfNotNull(goldenRef(ws.projects, p!!.id))
                        else {
                            baseParts = prepareWavs(base!!) { ctx.ensureActive() }
                            baseParts.map { part ->
                                val input = open(part.file).also { baseInputs += it; it.name = part.name }
                                baselineRef(input) { ctx.ensureActive() }
                            }
                        }
                    }
                } catch (c: CancellationException) { throw c } catch (t: Throwable) {
                    targets.forEach { it.state = ItemState.FAILED; it.error = "参照不可用：" + err(t) }; return@launch
                }
                if (refs.isEmpty()) {
                    noRef = true
                    notify("项目「${p?.name}」里没有可用的金样：请先登记金样，或改用临时基准"); refreshProjects(); return@launch
                }
                for ((i, item) in targets.withIndex()) {
                    if (item !in items) continue
                    if (item.importError != null) {
                        item.state = ItemState.FAILED; item.error = item.importError; continue
                    }
                    // 双声道基准与双声道 NG 同侧比较，单声道 NG 沿用左侧基准。
                    val ref = refs.getOrNull(item.side ?: 0) ?: refs.first()
                    val refName = when (ref) { is Ref.Goldens -> "金样组（" + ref.members + " 个）"; is Ref.Baseline -> ref.input.name }
                    item.state = ItemState.RUNNING
                    val share = 1f / targets.size; val p0 = i * share
                    try {
                        val r0 = ref
                        val (rep, info) = withContext(work) {
                            val ctx = coroutineContext
                            open(item.file).use { w ->
                                check(w.channels != 2) { "文件声道已变化，请移除后重新导入" }
                                val result = analyze(r0, w, sens, onProgress = { v -> postProgress(g, p0 + share * v) }, checkCancel = { ctx.ensureActive() })
                                val report = if (refs.size == 2 && item.side == null)
                                    result.copy(notes = result.notes + BASELINE_MULTI_CHANNEL_NOTE) else result
                                report to (w.channels to w.rate)
                            }
                        }
                        item.report = rep; item.channels = info.first; item.rate = info.second; item.baseName = refName; item.projectId = p?.id; item.sensitivity = sens
                        item.state = ItemState.DONE
                        rematch(listOf(item))
                    } catch (c: CancellationException) {
                        if (g == gen) item.state = ItemState.CANCELLED; throw c
                    } catch (t: Throwable) {
                        item.state = ItemState.FAILED; item.error = err(t)
                    }
                }
            } finally {
                baseInputs.forEach { runCatching { it.close() } }
                baseParts.filter { it.file != base }.forEach { it.file.delete() }
                // 已被新的一批或切换项目接管时不再改条目状态；没有参照时保持"待分析"
                if (g == gen && !noRef) targets.forEach { if (it.state == ItemState.QUEUED || it.state == ItemState.RUNNING) it.state = ItemState.CANCELLED }
                if (g == gen) progress = null
            }
        }
    }

    private fun postProgress(g: Int, v: Float) { scope.launch { if (g == gen) progress = v.coerceIn(0f, 1f) } }

    fun cancel() {
        gen++
        job?.cancel(); job = null
        items.forEach { if (it.state == ItemState.QUEUED || it.state == ItemState.RUNNING) it.state = ItemState.CANCELLED }
        progress = null
    }

    // ---------- 缺陷库 ----------

    var libraryTypes by mutableStateOf<List<DefectType>>(emptyList())
        private set
    var librarySamples by mutableStateOf<List<SampleRecord>>(emptyList())
        private set

    fun typeName(id: String): String = libraryTypes.firstOrNull { it.id == id }?.name ?: "（已删除的类型）"

    private suspend fun refreshLibrary() {
        val pid = currentProjectId
        val (t, s) = withContext(io) {
            if (pid == null) emptyList<DefectType>() to emptyList()
            else try { ws.library.types(pid) to ws.library.samples(pid) } catch (_: Exception) { emptyList<DefectType>() to emptyList() }
        }
        if (pid == currentProjectId) { libraryTypes = t; librarySamples = s }
    }

    private fun rematchAll() = rematch(compareDone())

    /** 库快照读一次；每项记匹配代数，旧结果晚到丢弃；项目已切换或报告已换的结果丢掉。 */
    private fun rematch(list: List<AnalysisItem>) {
        val pid = currentProjectId
        val jobs = list.mapNotNull { it.report?.let { rep -> Triple(it, rep, it.beginMatch()) } }
        if (jobs.isEmpty()) return
        scope.launch {
            val samples = try { withContext(io) { pid?.let { ws.library.matchable(it) } } }
                catch (c: CancellationException) { throw c } catch (_: Throwable) { null }
            for ((item, rep, g) in jobs) {
                val m = if (samples == null) null else try { withContext(work) { matchReport(rep, samples) } }
                    catch (c: CancellationException) { throw c } catch (_: Throwable) { null }
                if (pid == currentProjectId && item.report === rep) item.finishMatch(g, m)
            }
        }
    }

    private fun libOp(then: () -> Unit = {}, op: LibraryStore.(String) -> Unit) {
        val pid = currentProjectId ?: run { notify("先新建项目"); return }
        scope.launch {
            var ok = false
            try { withContext(io) { ws.library.op(pid) }; ok = true }
            catch (c: CancellationException) { throw c } catch (t: Throwable) { notify(err(t)) }
            refreshLibrary(); rematchAll()
            if (ok) then()
        }
    }

    /** 把已分析完成的文件一起加入缺陷库（同一组标签和备注）；未完成的跳过。 */
    fun addToLibrary(list: List<AnalysisItem>, labels: Set<String>, note: String) {
        val done = list.filter { it.state == ItemState.DONE && it.report != null && it.projectId == currentProjectId }
        if (done.isEmpty()) { notify("没有已分析完成的文件可加入"); return }
        val news = done.map { i ->
            val rep = i.report!!
            NewSample(labels, note.trim(), i.name, i.baseName, i.rate, rep.alignment.takeIf { it.reliable }?.delaySec, rep)
        }
        libOp(then = { notify("已加入缺陷库 ${news.size} 条（共 ${librarySamples.size} 条）") }) { pid ->
            val now = System.currentTimeMillis()
            news.forEachIndexed { k, s -> addSample(pid, s, UUID.randomUUID().toString(), now + k) }
        }
    }

    fun createType(name: String) { val n = name.trim().ifEmpty { return }; libOp { createType(it, n) } }
    fun renameType(id: String, name: String) { val n = name.trim().ifEmpty { return }; libOp { renameType(it, id, n) } }
    fun mergeTypes(from: String, into: String) = libOp { mergeTypes(it, from, into) }
    fun deleteType(id: String) = libOp { deleteType(it, id) }
    fun relabelSample(sampleId: String, labels: Set<String>) = libOp { relabel(it, sampleId, labels) }
    fun deleteSample(sampleId: String) = libOp { deleteSample(it, sampleId) }

    /** 关窗口时调用：停掉分析，删掉还没处理的导入临时目录（同步做，程序马上要退出）。 */
    fun dispose() {
        cancel()
        preparation?.cancel()
        items.forEach { it.release() }
        items = emptyList()
        pendingImport?.let { runCatching { it.dir.deleteRecursively() } }
        pendingImport = null
    }
}
