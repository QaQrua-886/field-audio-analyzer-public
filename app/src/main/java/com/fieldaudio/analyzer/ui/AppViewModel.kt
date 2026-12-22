package com.fieldaudio.analyzer.ui

import android.app.Application
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fieldaudio.analyzer.audio.AudioInfo
import com.fieldaudio.analyzer.audio.ByteSource
import com.fieldaudio.analyzer.audio.FileChannelSource
import com.fieldaudio.analyzer.audio.PcmParams
import com.fieldaudio.analyzer.audio.SampleReader
import com.fieldaudio.analyzer.audio.UnsupportedAudioException
import com.fieldaudio.analyzer.audio.outputFormatFor
import com.fieldaudio.analyzer.audio.parseWav
import com.fieldaudio.analyzer.audio.decodeToWav
import com.fieldaudio.analyzer.audio.sniffAudioMime
import com.fieldaudio.analyzer.compare.Finding
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.Source
import com.fieldaudio.analyzer.compare.compare
import com.fieldaudio.analyzer.compare.fingerprint
import com.fieldaudio.analyzer.compare.singleReference
import com.fieldaudio.analyzer.compare.goldenReference
import com.fieldaudio.analyzer.compare.registerGolden as registerGoldenCore
import com.fieldaudio.analyzer.compare.RegisterResult
import com.fieldaudio.analyzer.compare.Reference
import com.fieldaudio.analyzer.project.Project
import com.fieldaudio.analyzer.project.ProjectStore
import com.fieldaudio.analyzer.library.DefectType
import com.fieldaudio.analyzer.library.LibraryStore
import com.fieldaudio.analyzer.library.NewSample
import com.fieldaudio.analyzer.library.SampleRecord
import com.fieldaudio.analyzer.library.matchReport
import com.fieldaudio.analyzer.project.ArchiveContent
import com.fieldaudio.analyzer.project.ImportMode
import com.fieldaudio.analyzer.project.exportProject as exportProjectTo
import com.fieldaudio.analyzer.project.import as importInto
import com.fieldaudio.analyzer.project.readArchive
import com.fieldaudio.analyzer.compare.toNg
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import com.fieldaudio.analyzer.audio.writeMonoWav
import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.DiffCurve
import com.fieldaudio.analyzer.dsp.SpecSettings
import com.fieldaudio.analyzer.dsp.WindowType
import com.fieldaudio.analyzer.dsp.averagedSpectrum
import com.fieldaudio.analyzer.dsp.diffCurve
import com.fieldaudio.analyzer.edit.countClips
import com.fieldaudio.analyzer.playback.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import kotlin.coroutines.coroutineContext

data class FftSettings(val n: Int = 8192, val window: WindowType = WindowType.DEFAULT)

/** PCM 参数框的预览：时长与声道 0 开头 0.5 s 的样本。 */
class PcmPreview(val durationSec: Double, val samples: FloatArray, val frameCount: Long)

private const val LONG_FILE_SEC = 600.0

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val guidePrefs = app.getSharedPreferences("starter-guide", 0)
    var guide by mutableStateOf(if (guidePrefs.getBoolean("seen", false)) null else GuideState())
        private set
    fun startGuide() { guide = GuideState() }
    fun closeGuide() {
        guide = null
        guidePrefs.edit().putBoolean("seen", true).apply()
    }

    val pcmPrefs = PcmPrefs(app)
    private val displayPrefs = DisplayPrefs(app)

    /** 显示哪些模块（所有文件共用，持久保存）。 */
    var modules by mutableStateOf(displayPrefs.loadModules())
        private set

    /** 自定义色表（持久保存）。 */
    var customMaps by mutableStateOf(displayPrefs.loadCustomMaps())
        private set
    var colorDialog by mutableStateOf(false)

    /** 换色表只触发重新着色，不触发时频图重算。 */
    fun setColorMap(m: ColorMap, persist: Boolean = true) {
        specDisplay = specDisplay.copy(colorMap = m)
        if (persist) displayPrefs.saveColorMap(m)
    }

    fun saveCustomMap(m: ColorMap) {
        val named = m.copy(builtIn = false)
        customMaps = (customMaps.filter { it.name != named.name } + named).takeLast(MAX_CUSTOM_MAPS)
        displayPrefs.saveCustomMaps(customMaps)
        setColorMap(named)
    }

    fun deleteCustomMap(name: String) {
        customMaps = customMaps.filter { it.name != name }
        displayPrefs.saveCustomMaps(customMaps)
    }

    fun toggleModule(m: Module) {
        modules = modules.toggle(m)
        displayPrefs.saveModules(modules)
        syncSpectrograms()
    }

    /** 规则：文件已显示且勾了时频图 ⇔ 有时频图引擎。 */
    private fun syncSpectrograms() {
        val shown = roster.shownIds.toSet()
        slots.forEach { (id, s) -> s.setSpecActive(modules.spec && id in shown) }
    }

    val slots = mutableStateMapOf<FileId, FileSlot>()

    /** 打开文件清单：编号、是否显示、基准、当前文件。 */
    var roster by mutableStateOf(Roster())
        private set

    /** 等待用户填写 PCM 参数的文件（界面对队首弹参数框）。 */
    var pendingPcm by mutableStateOf<List<Uri>>(emptyList())
        private set

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun clearMessage() { _message.value = null }
    fun notify(msg: String) { _message.value = msg }

    var busy by mutableStateOf(false)
        private set

    private val _fftSettings = MutableStateFlow(FftSettings())
    val fftSettings: StateFlow<FftSettings> = _fftSettings.asStateFlow()

    var specSettings by mutableStateOf(SpecSettings())
        private set
    var specDisplay by mutableStateOf(SpecDisplay(colorMap = displayPrefs.loadColorMap()))

    /** FFT 平均谱视图状态：放在这里，切换标签页后保持。fftFreq = null 表示全频带。 */
    var fftLogFreq by mutableStateOf(true)
    var fftShowDiff by mutableStateOf(true)
    var fftFreq by mutableStateOf<AxisRange?>(null)
    var fftDb by mutableStateOf(FFT_DB_DEFAULT)

    /** 每个文件当前选区（无选区 = 整个文件）的 FFT 平均谱。 */
    var holds by mutableStateOf(com.fieldaudio.analyzer.dsp.SpectrumHolds())
    val spectra = mutableStateMapOf<FileId, AvgSpectrum>()
    private val spectrumJobs = HashMap<FileId, Job>()
    val spectrumBusy = mutableStateMapOf<FileId, Boolean>()

    /** 每个已显示的非基准文件相对基准的 FFT 差值（文件 − 基准）。 */
    val diffs: Map<FileId, DiffCurve> by derivedStateOf { baselineDiffs(roster.baseline, roster.shownIds, spectra.toMap()) }

    val player = Player().also { p -> p.onError = { _message.value = it } }
    var playing by mutableStateOf<FileId?>(null)
        private set

    init {
        // 播放自然结束时清除"正在播放"
        viewModelScope.launch { player.positionFrame.collect { if (it == null) playing = null } }
    }

    // ---------- 打开 ----------

    private val decodedDir = java.io.File(app.cacheDir, "decoded").also { it.deleteRecursively() } // 清理上次残留

    /** 正在解码的文件（名称, 进度 0..1）；null = 没有在解码。 */
    var decoding by mutableStateOf<Pair<String, Float>?>(null)
        private set
    private var decodeJob: Job? = null

    /** 取消当前文件的解码（队列里后面的文件继续）。 */
    fun cancelDecode() { decodeJob?.cancel() }

    private val openQueue = OpenQueue()
    /** 所有打开请求排成一队，由一个协程逐个处理（解码状态、取消按钮不会互相干扰）。 */
    private val openChannel = kotlinx.coroutines.channels.Channel<Uri>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    init {
        viewModelScope.launch { for (uri in openChannel) { try { processOpen(uri) } finally { if (uri !in pendingPcm) openQueue.done() } } }
    }

    /** 多选打开：连同排队、解码中的文件一起算，超出 10 个的忽略并提示。 */
    fun openMany(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val n = openQueue.admit(uris.size, roster.entries.size)
        if (n < uris.size) _message.value = "最多同时打开 $MAX_FILES 个文件，已忽略 ${uris.size - n} 个"
        uris.take(n).forEach { openChannel.trySend(it) }
    }

    /** WAV 直接打开；系统能解码的格式先解码；其余进入 PCM 参数队列。 */
    private suspend fun processOpen(uri: Uri) {
        if (looksLikeWav(uri)) { open(uri) { src -> parseWav(src) }; return }
        val mime = withContext(Dispatchers.IO) { sniffAudioMime(getApplication(), uri) }
        if (mime == null) { pendingPcm = pendingPcm + uri; return }
        val name = withContext(Dispatchers.IO) { displayName(uri) }
        decoding = name to 0f
        var lastPct = -1
        // 不作为子协程：解码出错不应取消整个打开队列
        val job = viewModelScope.async {
            decodeToWav(getApplication(), uri, decodedDir, name) { p ->
                val pct = (p * 100).toInt()
                if (pct != lastPct) { lastPct = pct; viewModelScope.launch { if (decoding != null) decoding = name to p } }
            }
        }
        decodeJob = job
        val dec = try { job.await() } catch (e: kotlinx.coroutines.CancellationException) {
            if (!coroutineContext.isActive) throw e
            _message.value = "已取消解码：$name"; null
        } catch (e: UnsupportedAudioException) {
            _message.value = "无法打开 $name：${e.message}"; null
        } catch (e: Exception) {
            _message.value = "解码失败 $name：${e.message ?: e.javaClass.simpleName}"; null
        } finally { decoding = null; decodeJob = null }
        if (dec != null) open(Uri.fromFile(dec.file), name, dec.sourceLabel, dec.file) { src -> parseWav(src) }
    }

    fun confirmPcm(uri: Uri, params: PcmParams) {
        pendingPcm = pendingPcm - uri
        pcmPrefs.save(params)
        viewModelScope.launch { try { open(uri) { src -> params.toAudioInfo(src.size) } } finally { openQueue.done() } }
    }

    fun skipPcm(uri: Uri) { pendingPcm = pendingPcm - uri; openQueue.done() }

    /** 另存为的目标文件：放在 ViewModel 里，文件选择器返回时 Activity 被重建也不丢。 */
    var saveTarget: FileId? = null

    /** 打开 [uri]；[temp] 为解码出的临时文件，打开失败或关闭文件时删除。 */
    private suspend fun open(uri: Uri, displayAs: String? = null, sourceLabel: String? = null, temp: java.io.File? = null,
                             parse: (ByteSource) -> AudioInfo) {
        busy = true
        val opened = mutableListOf<Opened>()
        val unclaimed = mutableListOf<java.io.File>()
        if (temp != null) unclaimed += temp
        try {
            withContext(Dispatchers.IO) {
                val name = displayAs ?: displayName(uri)
                fun readInput(u: Uri, label: String, cached: java.io.File?, parser: (ByteSource) -> AudioInfo): Opened {
                    val pfd = resolver.openFileDescriptor(u, "r") ?: throw UnsupportedAudioException("无法读取文件")
                    val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
                    try {
                        val src = FileChannelSource(stream.channel)
                        val info = parser(src)
                        if (info.frameCount <= 0) throw UnsupportedAudioException("文件里没有音频数据")
                        return Opened(label, stream, src, info, cached)
                    } catch (e: Throwable) {
                        stream.close(); throw e
                    }
                }
                val input = readInput(uri, name, temp, parse)
                if (input.info.channels == 2) {
                    val ctx = coroutineContext
                    val pair = input.stream.use {
                        com.fieldaudio.analyzer.audio.splitStereo(input.src, input.info, name, decodedDir) { ctx.ensureActive() }
                            .also { parts -> unclaimed.addAll(parts.map { it.file }) }
                    }
                    for (part in pair) opened += readInput(Uri.fromFile(part.file), part.name, part.file, ::parseWav)
                } else opened += input
            }
            // 一对一起接收或拒绝，避免只剩一个位置时静默漏掉右声道。
            if (roster.freeSlots() < opened.size) {
                notify(if (opened.size == 2) "双声道需要两个空位，请先关闭部分文件" else "最多同时打开 $MAX_FILES 个文件")
                return
            }
            val stereo = opened.size == 2
            val showPair = stereo && roster.shownIds.size < 2
            val sec = opened.first().info.let { it.frameCount.toDouble() / it.sampleRate }
            for ((index, o) in opened.toList().withIndex()) {
                val (next, id) = checkNotNull(roster.add(o.name))
                slots[id] = FileSlot(o.name, o.info, SampleReader(o.src, o.info), viewModelScope, specSettings,
                    onError = { e -> _message.value = "后台处理出错：" + (e.message ?: e.javaClass.simpleName) },
                    sourceLabel = sourceLabel,
                    stereoSide = if (!stereo) null else if (index == 0) "左" else "右",
                ) { runCatching { o.stream.close() }; o.temp?.delete() }
                opened.remove(o)
                o.temp?.let { unclaimed.remove(it) }
                roster = if (showPair) next.setShown(id, true) else next
                recomputeSpectrum(id)
            }
            if (sec > LONG_FILE_SEC) _message.value = "文件较长（%.1f 分钟），处理可能变慢".format(sec / 60)
            syncSpectrograms()
        } catch (e: UnsupportedAudioException) {
            _message.value = "无法打开：${e.message}"
        } catch (e: IllegalArgumentException) {
            _message.value = "参数无效：${e.message}"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _message.value = "打开失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            busy = false
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                opened.forEach { runCatching { it.stream.close() } }
                unclaimed.forEach { it.delete() }
            }
        }
    }

    private class Opened(val name: String, val stream: FileInputStream, val src: FileChannelSource, val info: AudioInfo, val temp: java.io.File?)

    fun closeFile(id: FileId) {
        if (playing == id) stopPlayback()
        spectrumJobs.remove(id)?.cancel()
        spectrumBusy.remove(id)
        spectra.remove(id)
        slots.remove(id)?.close()
        roster = roster.remove(id)
        dropCompareResults(id)
    }

    /** 关闭的文件相关的对比结果作废（编号会被新文件复用，不能留着指向别的录音）。 */
    private fun dropCompareResults(id: FileId) {
        if (compareRuns.none { it.baseId == id || it.ngId == id }) return
        if (compareRuns.any { it.baseId == id }) {
            cancelCompare(); compareRuns = emptyList(); comparePanel = false
        } else {
            compareRuns = compareRuns.filter { it.ngId != id }
            if (compareRuns.isEmpty()) comparePanel = false
        }
        compareTab = compareTab.coerceIn(0, maxOf(0, compareRuns.size - 1))
        if (focusPair?.let { (b, n) -> b == id || n == id } == true) focusPair = null
        if (selectedFinding != null && compareRuns.none { r -> r.report?.findings?.contains(selectedFinding) == true }) selectedFinding = null
        updateHighlights()
    }

    fun setShown(id: FileId, shown: Boolean) { roster = roster.setShown(id, shown); syncSpectrograms() }
    fun setBaseline(id: FileId) { roster = roster.setBaseline(id) }
    fun setCurrent(id: FileId) { roster = roster.setCurrent(id) }

    /** PCM 参数框预览（IO 线程读取）。参数无效时返回 null。 */
    suspend fun pcmPreview(uri: Uri, params: PcmParams): PcmPreview? = withContext(Dispatchers.IO) {
        runCatching {
            resolver.openFileDescriptor(uri, "r")!!.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { stream ->
                    val src = FileChannelSource(stream.channel)
                    val info = params.toAudioInfo(src.size)
                    val n = minOf(info.frameCount, (info.sampleRate / 2).toLong()).toInt()
                    val out = FloatArray(n)
                    val got = SampleReader(src, info).readChannel(0, 0, n, out)
                    PcmPreview(info.frameCount.toDouble() / info.sampleRate, out.copyOf(got), info.frameCount)
                }
            }
        }.getOrNull()
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "未命名"
    }

    // ---------- 声道、选区、增益 ----------

    fun setChannel(id: FileId, ch: Int) {
        val s = slots[id] ?: return
        if (playing == id) stopPlayback()
        s.selectChannel(ch)
        recomputeSpectrum(id)
    }

    fun setSelection(id: FileId, sel: Selection?) {
        val s = slots[id] ?: return
        if (s.selection == sel) return
        s.selection = sel
        recomputeSpectrum(id)
    }

    fun applyGain(id: FileId, db: Float) {
        slots[id]?.applyGain(db) ?: return
        recomputeSpectrum(id)
    }

    fun undo(id: FileId) { if (slots[id]?.undo() == true) recomputeSpectrum(id) }
    fun redo(id: FileId) { if (slots[id]?.redo() == true) recomputeSpectrum(id) }

    // ---------- FFT ----------

    fun setFftSettings(s: FftSettings) {
        if (s == _fftSettings.value) return
        _fftSettings.value = s
        slots.keys.toList().forEach { recomputeSpectrum(it) }
    }

    fun updateSpecSettings(s: SpecSettings) {
        specSettings = s
        slots.values.forEach { it.setSpecSettings(s) }
    }

    private fun recomputeSpectrum(id: FileId) {
        spectrumJobs.remove(id)?.cancel()
        val slot = slots[id] ?: return
        val settings = _fftSettings.value
        val src = slot.edited
        val (start, end) = slot.exportFrames()
        spectra.remove(id) // 重算失败或尚未结束时不能保持过期曲线
        spectrumBusy[id] = true
        spectrumJobs[id] = slot.scope.launch {
            try {
                val spec = withContext(Dispatchers.Default) {
                    val ctx = coroutineContext
                    averagedSpectrum(src, start, end, slot.sampleRate, settings.n, settings.window,
                        checkCancel = { ctx.ensureActive() })
                }
                spectra[id] = spec
            } finally {
                // 被新任务替换时不清标记（新任务还在算）
                if (spectrumJobs[id] === coroutineContext[Job]) spectrumBusy[id] = false
            }
        }
    }

    // ---------- 对比 ----------

    /** 没有当前项目时用的灵敏度（DisplayPrefs）；有项目时用项目的，见 [sensitivity]。 */
    private var globalSensitivity by mutableStateOf(displayPrefs.loadSensitivity())
    val sensitivity: Sensitivity get() = currentProject?.sensitivity ?: globalSensitivity
    /** 本轮对比（每个 NG 一项）。 */
    var compareRuns by mutableStateOf<List<CompareRun>>(emptyList())
        private set
    /** 结果面板当前标签页（compareRuns 的下标）。 */
    var compareTab by mutableStateOf(0)
        private set
    /** 对比进度 0..1；null = 没有在对比。 */
    var compareProgress by mutableStateOf<Float?>(null)
        private set
    var comparePanel by mutableStateOf(false)
    var showDiffOverlay by mutableStateOf(false)
        private set
    /** 最近一次跳转的发现（高亮为选中）。 */
    var selectedFinding by mutableStateOf<Finding?>(null)
        private set
    private var compareJob: Job? = null
    /** 最近一次跳转的（基准, NG），图区把这两行排到最前；jumpSeq 每次跳转 +1（滚回顶部）。 */
    var focusPair by mutableStateOf<Pair<FileId, FileId>?>(null)
        private set
    var jumpSeq by mutableStateOf(0)
        private set
    /** 每次开始 / 取消 +1；旧任务的进度回调和 finally 只在代数仍是自己时才写状态（避免覆盖新一轮）。 */
    @Volatile private var compareGen = 0

    fun changeBands(bands: com.fieldaudio.analyzer.library.DiagnosticBands) {
        val id = currentProject?.id ?: return
        storeOp { setBands(id, bands) }
    }

    fun changeSensitivity(s: Sensitivity) {
        if (s == sensitivity) return
        val p = currentProject
        val rerun = { if (compareRuns.isNotEmpty()) startCompare() }
        if (p != null) storeOp(then = rerun) { setSensitivity(p.id, s) }
        else { globalSensitivity = s; displayPrefs.saveSensitivity(s); rerun() }
    }

    /** 工具栏"对比"：对比中 → 取消；有结果但面板关着 → 打开面板；否则开始对比。 */
    fun onCompareButton() {
        when {
            compareProgress != null -> cancelCompare()
            // 项目页开着时它盖在结果面板上面：一并关掉，结果才看得见
            compareRuns.isNotEmpty() && (!comparePanel || projectPanel) -> { comparePanel = true; projectPanel = false }
            else -> startCompare()
        }
    }

    fun setOverlay(on: Boolean) { showDiffOverlay = on; updateHighlights() }

    fun selectCompareTab(i: Int) { compareTab = i; updateHighlights() }

    // ---------- 项目与金样 ----------

    private val projectStore = ProjectStore(java.io.File(app.filesDir, "projects"))
    /** 全部项目（只读 project.json，不读金样文件，很快）。 */
    var projects by mutableStateOf(projectStore.list())
        private set
    private var currentProjectId by mutableStateOf(displayPrefs.loadProjectId())
    val currentProject: Project? get() = projects.firstOrNull { it.id == currentProjectId }
    var projectPanel by mutableStateOf(false)
    /** 用户在对比面板里选的参照；null = 按默认（有金样用金样组）。 */
    private var chosenRefMode by mutableStateOf<RefMode?>(null)
    val goldenCount: Int get() = currentProject?.goldens?.count { it.ok } ?: 0
    val refMode: RefMode get() = refModeFor(goldenCount > 0, chosenRefMode)
    /** 正在登记金样的文件。 */
    var registering by mutableStateOf<FileId?>(null)
        private set

    private suspend fun refreshProjects() { projects = withContext(Dispatchers.IO) { projectStore.list() } }

    /**
     * 项目存储的写操作放到 IO 线程（存储加了锁，导入 / 登记写文件时会持锁，主线程不能等它），
     * 完成后刷新项目列表再执行 [then]。
     */
    private fun storeOp(then: () -> Unit = {}, op: ProjectStore.() -> Unit) {
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { projectStore.op() } }
            catch (t: Throwable) { notify("项目操作失败：" + (t.message ?: t.javaClass.simpleName)) }
            refreshProjects(); refreshLibrary(); then()
        }
    }

    fun openProjectPanel(open: Boolean) { projectPanel = open; libraryPanel = false; if (open) comparePanel = false }

    fun createProject(name: String) {
        val n = name.trim().ifEmpty { return }
        var id: String? = null
        storeOp(then = { id?.let { switchProject(it) } }) { id = create(n).id }
    }

    fun renameProject(id: String, name: String) {
        val n = name.trim().ifEmpty { return }
        storeOp { rename(id, n) }
    }

    fun deleteProject(id: String) {
        if (currentProjectId == id) switchProject(null)
        storeOp { delete(id) }
    }

    fun switchProject(id: String?) {
        if (id == currentProjectId) return
        currentProjectId = id
        displayPrefs.saveProjectId(id)
        chosenRefMode = null
        libraryPanel = false
        viewModelScope.launch { refreshLibrary(); rematchAll() }
    }

    // ---------- 缺陷库 ----------

    private val libraryStore = LibraryStore(projectStore)
    /** 当前项目的缺陷类型（第一个总是 OK）；没有项目时为空。 */
    var libraryTypes by mutableStateOf<List<DefectType>>(emptyList())
        private set
    var librarySamples by mutableStateOf<List<SampleRecord>>(emptyList())
        private set
    var libraryPanel by mutableStateOf(false)

    init { viewModelScope.launch { refreshLibrary() } }

    fun typeName(id: String): String = libraryTypes.firstOrNull { it.id == id }?.name ?: "（已删除的类型）"

    private suspend fun refreshLibrary() {
        val pid = currentProjectId
        val (t, smp) = withContext(Dispatchers.IO) {
            if (pid == null) emptyList<DefectType>() to emptyList()
            else try { libraryStore.types(pid) to libraryStore.samples(pid) } catch (_: Exception) { emptyList<DefectType>() to emptyList() }
        }
        if (pid == currentProjectId) { libraryTypes = t; librarySamples = smp }
    }

    private fun computeMatch(run: CompareRun) = rematch(listOf(run))

    private fun rematchAll() = rematch(compareRuns.filter { it.state == RunState.DONE })

    /**
     * 为 [runs] 算"可能的问题"：可匹配样本在 IO 线程上读一次（快照），每个 run 在计算线程上匹配，结果写回主线程。
     * 每个 run 记匹配代数，后发起的作废先发起的；项目已切换或报告已换的结果丢掉。
     */
    private fun rematch(runs: List<CompareRun>) {
        val pid = currentProjectId
        val jobs = runs.mapNotNull { r -> r.report?.let { rep -> Triple(r, rep, r.beginMatch()) } }
        if (jobs.isEmpty()) return
        viewModelScope.launch {
            val samples = try { withContext(Dispatchers.IO) { pid?.let { libraryStore.matchable(it) } } }
                catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (_: Throwable) { null }
            for ((r, rep, gen) in jobs) {
                val m = if (samples == null) null else try { withContext(Dispatchers.Default) { matchReport(rep, samples) } }
                    catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (_: Throwable) { null }
                if (pid == currentProjectId && r.report === rep) r.finishMatch(gen, m)
            }
        }
    }

    /** 缺陷库写操作：IO 线程，完成后刷新库并重算已完成的对比。 */
    private fun libOp(then: () -> Unit = {}, op: LibraryStore.(String) -> Unit) {
        val pid = currentProjectId ?: run { notify("先新建项目"); return }
        viewModelScope.launch {
            var ok = false
            try { withContext(Dispatchers.IO) { libraryStore.op(pid) }; ok = true }
            catch (t: Throwable) { notify(t.message ?: t.javaClass.simpleName) }
            refreshLibrary(); rematchAll()
            if (ok) then()
        }
    }

    fun addToLibrary(run: CompareRun, labels: Set<String>, note: String) {
        val rep = run.report ?: return
        val rate = slots[run.ngId]?.sampleRate ?: 0
        val delay = rep.alignment.takeIf { it.reliable }?.delaySec
        val s = NewSample(labels, note.trim(), run.ngName, run.baseName, rate, delay, rep)
        libOp(then = { notify("已加入缺陷库（共 ${librarySamples.size} 条）") }) { pid ->
            addSample(pid, s, java.util.UUID.randomUUID().toString(), System.currentTimeMillis())
        }
    }

    fun createType(name: String) { val n = name.trim().ifEmpty { return }; libOp { createType(it, n) } }
    fun renameType(id: String, name: String) { val n = name.trim().ifEmpty { return }; libOp { renameType(it, id, n) } }
    fun mergeTypes(from: String, into: String) = libOp { mergeTypes(it, from, into) }
    fun deleteType(id: String) = libOp { deleteType(it, id) }
    fun relabelSample(sampleId: String, labels: Set<String>) = libOp { relabel(it, sampleId, labels) }
    fun deleteSample(sampleId: String) = libOp { deleteSample(it, sampleId) }

    fun chooseRefMode(m: RefMode) {
        if (m == refMode) return
        chosenRefMode = m
        if (compareRuns.isNotEmpty()) startCompare()
    }

    /** 把文件 [id]（整段、当前声道）登记为当前项目的金样。 */
    fun registerGolden(id: FileId) {
        val p = currentProject ?: run { notify("先新建项目"); return }
        val slot = slots[id] ?: return
        if (registering != null) { notify("正在登记另一个文件，请稍候"); return }
        registering = id
        viewModelScope.launch {
            try {
                val anchor = withContext(Dispatchers.IO) { projectStore.loadGoldens(p.id).firstOrNull() }
                val src = slot.edited
                val res = slot.runInSlot {
                    val ctx = coroutineContext
                    registerGoldenCore(anchor, src, slot.sampleRate, slot.frameCount, slot.channel, slot.name,
                        java.util.UUID.randomUUID().toString(), System.currentTimeMillis(), checkCancel = { ctx.ensureActive() })
                }
                when (res) {
                    is RegisterResult.Rejected -> notify(res.reason)
                    is RegisterResult.Ok -> {
                        withContext(Dispatchers.IO) { projectStore.addGolden(p.id, res.golden) }
                        refreshProjects()
                        // 按登记的那个项目计数（登记期间用户可能切换了项目）
                        notify("已登记到「${p.name}」（共 ${projects.firstOrNull { it.id == p.id }?.goldens?.count { it.ok } ?: 0} 个金样）")
                    }
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                if (!coroutineContext.isActive) throw c
                notify("文件已关闭，未登记")
            } catch (t: Throwable) {
                notify("登记失败：" + (t.message ?: t.javaClass.simpleName))
            } finally {
                registering = null
            }
        }
    }

    /** 导出文件名：项目名.faproj.zip（去掉文件名里不允许的字符）。 */
    fun exportName(): String = (currentProject?.name ?: "项目").replace(Regex("""[\\/:*?"<>|]"""), "_") + ".faproj.zip"

    fun exportCurrentProject(target: Uri) {
        val p = currentProject ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    (resolver.openOutputStream(target, "wt") ?: throw java.io.IOException("无法写入")).use { exportProjectTo(projectStore, p.id, it) }
                }
                notify("已导出项目「${p.name}」")
            } catch (t: Throwable) { notify("导出失败：" + (t.message ?: t.javaClass.simpleName)) }
        }
    }

    /** 解开后等待用户选择合并 / 覆盖的项目包（有同名项目时）。 */
    var pendingImport by mutableStateOf<ArchiveContent?>(null)
        private set

    fun importProject(source: Uri) {
        viewModelScope.launch {
            try {
                val content = withContext(Dispatchers.IO) {
                    val tmp = java.io.File(getApplication<Application>().cacheDir, "import").apply { deleteRecursively(); mkdirs() }
                    (resolver.openInputStream(source) ?: throw java.io.IOException("无法读取")).use { readArchive(it, tmp) }
                }
                if (projects.any { it.name == content.name }) pendingImport = content else finishImport(content, ImportMode.NEW)
            } catch (t: Throwable) { notify("导入失败：" + (t.message ?: t.javaClass.simpleName)) }
        }
    }

    /** 同名项目的选择；[mode] = null 为取消。 */
    fun resolveImport(mode: ImportMode?) {
        val c = pendingImport ?: return
        pendingImport = null
        if (mode == null) { c.dir.deleteRecursively(); return }
        viewModelScope.launch { finishImport(c, mode) }
    }

    private suspend fun finishImport(c: ArchiveContent, mode: ImportMode) {
        try {
            val p = withContext(Dispatchers.IO) { projectStore.importInto(c, mode) }
            refreshProjects(); switchProject(p.id)
            notify("已导入项目「${p.name}」（${p.goldens.count { it.ok }} 个金样）")
        } catch (t: Throwable) { notify("导入失败：" + (t.message ?: t.javaClass.simpleName)) }
        finally { withContext(Dispatchers.IO) { c.dir.deleteRecursively() } }
    }

    fun removeGolden(goldenId: String) {
        val p = currentProject ?: return
        storeOp { removeGolden(p.id, goldenId) }
    }

    /**
     * 基准 = roster.baseline；NG = 已显示的非基准文件（只开了两个文件时就是另一个）。
     * 基准指纹在基准的 runInSlot 里算一次；每个 NG 在"基准 runInSlot ⊃ NG runInSlot"里运行，
     * 关闭任一文件都会取消并等它停下后才关句柄。
     */
    fun startCompare() {
        cancelCompare()
        projectPanel = false
        val open = roster.entries.map { it.id }.filter { slots[it] != null }
        val project = currentProject
        if (refMode == RefMode.GOLDEN && project != null) { startGoldenCompare(project, compareTargets(roster.shownIds, open, roster.baseline, RefMode.GOLDEN)); return }
        val base = roster.baseline
        val baseSlot = base?.let { slots[it] }
        val ngs = compareTargets(roster.shownIds, open, base, RefMode.BASELINE)
        if (base == null || baseSlot == null || ngs.isEmpty()) { notify("请至少打开两个文件并设一个基准"); return }
        val runs = ngs.map { CompareRun(it, base, slots[it]!!.name, baseSlot.name) }
        compareRuns = runs; compareTab = 0; comparePanel = true; selectedFinding = null; focusPair = null
        updateHighlights()
        compareProgress = 0f
        val sens = sensitivity
        val gen = ++compareGen
        compareJob = viewModelScope.launch {
            try {
                val refSrc = baseSlot.edited
                val (s, e) = baseSlot.exportFrames()
                val fp = try {
                    baseSlot.runInSlot {
                        val ctx = coroutineContext
                        fingerprint(refSrc, baseSlot.sampleRate, s, e, totalFrames = baseSlot.frameCount, checkCancel = { ctx.ensureActive() })
                    }
                } catch (c: kotlinx.coroutines.CancellationException) {
                    coroutineContext.ensureActive() // 是整个对比被取消：向上抛
                    runs.forEach { it.state = RunState.CANCELLED }; return@launch // 基准被关闭
                } catch (t: Throwable) {
                    runs.forEach { it.state = RunState.FAILED; it.error = "基准分析失败：" + (t.message ?: t.javaClass.simpleName) }
                    return@launch
                }
                val ref = singleReference(fp)
                if (gen == compareGen) compareProgress = 0.4f
                for ((i, run) in runs.withIndex()) {
                    val ngSlot = slots[run.ngId]
                    if (ngSlot == null) { run.state = RunState.CANCELLED; continue }
                    run.state = RunState.RUNNING
                    val share = 0.6f / runs.size; val base0 = 0.4f + i * share
                    try {
                        val ngSrc = ngSlot.edited
                        val rep = baseSlot.runInSlot {
                            ngSlot.runInSlot {
                                val ctx = coroutineContext
                                compare(ref, refSrc, baseSlot.sampleRate, baseSlot.frameCount, ngSrc, ngSlot.sampleRate, ngSlot.frameCount, sens,
                                    onProgress = { p -> postProgress(gen, base0 + share * ((p - 0.4f) / 0.6f).coerceIn(0f, 1f)) },
                                    checkCancel = { ctx.ensureActive() })
                            }
                        }
                        run.report = rep
                        run.state = RunState.DONE
                        computeMatch(run)
                        if (i == compareTab) updateHighlights()
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        coroutineContext.ensureActive()
                        run.state = RunState.CANCELLED
                        if (slots[base] == null) { runs.forEach { if (it.state == RunState.QUEUED) it.state = RunState.CANCELLED }; return@launch }
                    } catch (t: Throwable) {
                        run.state = RunState.FAILED
                        run.error = t.message ?: t.javaClass.simpleName
                    }
                }
            } finally {
                if (gen == compareGen) compareProgress = null
            }
        }
    }

    /**
     * 金样组对比：金样在开始时读一次（快照），之后删除金样 / 切换项目不影响本次；每个 NG 在自己的 runInSlot 里运行。
     */
    private fun startGoldenCompare(project: Project, ngs: List<FileId>) {
        if (ngs.isEmpty()) { notify("请先打开并勾选要对比的文件"); return }
        val name = "金样组（${project.goldens.count { it.ok }} 个）"
        val runs = ngs.map { CompareRun(it, null, slots[it]!!.name, name) }
        compareRuns = runs; compareTab = 0; comparePanel = true; selectedFinding = null; focusPair = null
        updateHighlights()
        compareProgress = 0f
        val sens = sensitivity
        val gen = ++compareGen
        compareJob = viewModelScope.launch {
            try {
                val ref: Reference? = try {
                    withContext(Dispatchers.Default) { projectStore.loadGoldens(project.id).takeIf { it.isNotEmpty() }?.let { goldenReference(it) } }
                } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (t: Throwable) { null }
                if (ref == null) {
                    runs.forEach { it.state = RunState.FAILED; it.error = "项目里没有可用的金样" }
                    return@launch
                }
                // 元数据里可用但读不出来的金样（同长度损坏）不算：标签显示实际参与计算的个数
                runs.forEach { it.baseName = "金样组（${ref.members} 个）" }
                val refRate = ref.fp.rate
                val refFrames = Math.round(ref.fp.endSec * refRate)
                if (gen == compareGen) compareProgress = 0.4f
                for ((i, run) in runs.withIndex()) {
                    val ngSlot = slots[run.ngId]
                    if (ngSlot == null) { run.state = RunState.CANCELLED; continue }
                    run.state = RunState.RUNNING
                    val share = 0.6f / runs.size; val base0 = 0.4f + i * share
                    try {
                        val ngSrc = ngSlot.edited
                        run.report = ngSlot.runInSlot {
                            val ctx = coroutineContext
                            compare(ref, null, refRate, refFrames, ngSrc, ngSlot.sampleRate, ngSlot.frameCount, sens,
                                onProgress = { p -> postProgress(gen, base0 + share * ((p - 0.4f) / 0.6f).coerceIn(0f, 1f)) },
                                checkCancel = { ctx.ensureActive() })
                        }
                        run.state = RunState.DONE
                        computeMatch(run)
                        if (i == compareTab) updateHighlights()
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        coroutineContext.ensureActive()
                        run.state = RunState.CANCELLED // 这个 NG 被关闭
                    } catch (t: Throwable) {
                        run.state = RunState.FAILED
                        run.error = t.message ?: t.javaClass.simpleName
                    }
                }
            } finally {
                if (gen == compareGen) compareProgress = null
            }
        }
    }

    /** 进度回调在计算线程上：切回主线程再写 Compose 状态，写之前确认仍是这一轮。 */
    private fun postProgress(gen: Int, v: Float) {
        viewModelScope.launch(Dispatchers.Main) { if (gen == compareGen) compareProgress = v }
    }

    fun cancelCompare() {
        compareGen++
        compareJob?.cancel(); compareJob = null
        compareRuns.forEach { if (it.state == RunState.QUEUED || it.state == RunState.RUNNING) it.state = RunState.CANCELLED }
        compareProgress = null
    }

    /** 两个文件跳到同一事件：显示两者、勾上时频图、按延时换算视口、频段放大、高亮该框。 */
    fun jumpTo(ngId: FileId, f: Finding) {
        val run = compareRuns.firstOrNull { it.ngId == ngId } ?: return
        val rep = run.report ?: return
        // 金样组时没有基准文件：只动 NG
        val b = run.baseId?.let { slots[it] }; val n = slots[ngId]
        if (n == null || (run.baseId != null && b == null)) { notify("文件已关闭"); return }
        selectedFinding = f
        focusPair = (run.baseId ?: ngId) to ngId
        jumpSeq++
        roster = roster.setShown(ngId, true).let { r -> run.baseId?.let { r.setShown(it, true) } ?: r }
        if (!modules.spec && f.source != Source.FFT) toggleModule(Module.SPEC) else syncSpectrograms()
        if (f.source == Source.FFT && !modules.fft) toggleModule(Module.FFT)
        val al = rep.alignment
        val toNg: (Double) -> Double = { if (al.reliable) al.toNg(it) else it }
        f.refTime?.let { t ->
            val (rw, nw) = jumpWindow(t, toNg, b?.durationSec ?: Double.MAX_VALUE, n.durationSec)
            b?.viewport?.show((rw.startSec * b.sampleRate).toLong(), (rw.endSec * b.sampleRate).toLong())
            n.viewport.show((nw.startSec * n.sampleRate).toLong(), (nw.endSec * n.sampleRate).toLong())
        }
        f.freq?.let { (lo, hi) ->
            val lo2 = lo / 1.5; val hi2 = hi * 1.5
            if (b != null) b.freqRange = AxisRange(lo2, minOf(hi2, b.sampleRate / 2.0))
            n.freqRange = AxisRange(lo2, minOf(hi2, n.sampleRate / 2.0))
            if (f.source == Source.FFT) fftFreq = AxisRange(lo2, minOf(hi2, minOf(b?.sampleRate ?: n.sampleRate, n.sampleRate) / 2.0))
        }
        val i = compareRuns.indexOf(run)
        if (i >= 0) compareTab = i
        updateHighlights()
    }

    /** 当前标签页 NG 的高亮：叠加层打开时为全部时频框，另加选中的发现；其他文件清空。 */
    private fun updateHighlights() {
        slots.values.forEach { it.highlights = emptyList() }
        val run = compareRuns.getOrNull(compareTab) ?: return
        val rep = run.report ?: return
        val b = run.baseId?.let { slots[it] ?: return }; val n = slots[run.ngId] ?: return
        val al = rep.alignment
        val sel = selectedFinding?.takeIf { it in rep.findings }
        val list = rep.findings.filter { it.refTime != null && (it === sel || (showDiffOverlay && it.source == Source.TF)) }
        fun box(f: Finding, rate: Int, map: (Double) -> Double) = HighlightBox(
            (map(f.refTime!!.startSec) * rate).toLong(), (map(f.refTime.endSec) * rate).toLong(),
            f.freq?.first, f.freq?.second, f === sel)
        if (b != null) b.highlights = list.map { box(it, b.sampleRate) { t -> t } }
        n.highlights = list.map { box(it, n.sampleRate) { t -> if (al.reliable) al.toNg(t) else t } }
    }

    // ---------- 播放 ----------

    /** 有选区播放选区，否则从光标播放到末尾。 */
    fun play(id: FileId) {
        val s = slots[id] ?: return
        val (start, end) = s.selection?.let { s.exportFrames() } ?: (s.cursorFrame to s.frameCount)
        player.play(s.edited, s.sampleRate, start, end)
        playing = id
    }

    /** 增益试听：按当前播放范围播放，临时乘以 [db] 增益，不写入修改记录。 */
    fun previewGain(id: FileId, db: Float) {
        val s = slots[id] ?: return
        val (start, end) = s.selection?.let { s.exportFrames() } ?: (s.cursorFrame to s.frameCount)
        val g = Math.pow(10.0, db / 20.0).toFloat()
        val base = s.edited
        player.play({ pos, count, out -> base.read(pos, count, out).also { n -> for (i in 0 until n) out[i] *= g } },
            s.sampleRate, start, end)
        playing = id
    }

    /** 文件头是否为 RIFF/WAVE（决定直接打开还是弹 PCM 参数框）。 */
    suspend fun looksLikeWav(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            resolver.openInputStream(uri)!!.use { ins ->
                val b = ByteArray(12)
                var n = 0
                while (n < 12) { val r = ins.read(b, n, 12 - n); if (r < 0) break; n += r }
                n == 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WAVE"
            }
        }.getOrDefault(false)
    }

    fun stopPlayback() {
        player.stop()
        playing = null
    }

    // ---------- 保存 ----------

    /** 削波点数；文件在统计期间被关闭或读取出错时返回 -1。 */
    suspend fun clipCountForSave(id: FileId): Long {
        val s = slots[id] ?: return -1
        val (start, end) = s.exportFrames()
        val src = s.edited
        return try {
            s.runInSlot {
                val ctx = coroutineContext
                src.countClips(start, end) { ctx.ensureActive() }
            }
        } catch (e: Exception) {
            if (e !is kotlinx.coroutines.CancellationException) _message.value = "统计削波失败：${e.message}"
            -1
        }
    }

    fun suggestedName(id: FileId): String =
        defaultSaveName(slots[id]?.name ?: "录音", java.time.LocalTime.now())

    fun save(id: FileId, target: Uri) {
        val s = slots[id] ?: return
        val (start, end) = s.exportFrames()
        val src = s.edited
        val format = outputFormatFor(s.info.format)
        s.scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    // 有的文件管理器不支持 "wt"，会抛 FileNotFoundException 而不是返回 null
                    val out = try { resolver.openOutputStream(target, "wt") } catch (_: java.io.FileNotFoundException) { null }
                        ?: resolver.openOutputStream(target, "w")
                        ?: throw IllegalStateException("无法写入目标文件")
                    out.use {
                        writeMonoWav(it, s.sampleRate, format, end - start) { off, buf, n ->
                            val got = src.read(start + off, n, buf)
                            if (got < n) buf.fill(0f, maxOf(0, got), n)
                        }
                    }
                }
                _message.value = "已保存（%.2f 秒，单声道）".format((end - start).toDouble() / s.sampleRate)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _message.value = "保存已取消（文件已关闭）"
                throw e
            } catch (e: Exception) {
                _message.value = "保存失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    override fun onCleared() {
        player.stop()
        slots.keys.toList().forEach { id -> slots.remove(id)?.close() }
    }
}

/** FFT 视图默认纵轴范围（dBFS）。 */
val FFT_DB_DEFAULT = AxisRange(-140.0, 10.0)

/** 每个 [shown] 中非基准文件的"文件 − 基准"差值；基准没有谱时为空。 */
fun baselineDiffs(baseline: FileId?, shown: List<FileId>, spectra: Map<FileId, AvgSpectrum>): Map<FileId, DiffCurve> {
    val base = baseline?.let { spectra[it] } ?: return emptyMap()
    return shown.filter { it != baseline }.mapNotNull { id -> spectra[id]?.let { id to diffCurve(it, base) } }.toMap()
}

/** 光标处"文件 − 基准"的差值（与差值曲线一致）；超出两者公共频段返回 null。 */
fun diffAt(d: DiffCurve, hz: Double): Float? {
    if (hz < 0 || hz > d.maxFreqHz || d.diff.isEmpty()) return null
    val bin = if (d.freqHz.size > 1) d.freqHz[1] - d.freqHz[0] else return d.diff[0]
    val x = hz / bin
    val i = x.toInt().coerceIn(0, d.diff.size - 1)
    if (i >= d.diff.size - 1) return d.diff.last()
    val t = (x - i).toFloat()
    return d.diff[i] + (d.diff[i + 1] - d.diff[i]) * t
}
