package com.fieldaudio.analyzer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fieldaudio.analyzer.audio.AudioInfo
import com.fieldaudio.analyzer.audio.MinMaxPyramid
import com.fieldaudio.analyzer.audio.SampleReader
import com.fieldaudio.analyzer.dsp.SpecSettings
import com.fieldaudio.analyzer.dsp.SpectrogramEngine
import com.fieldaudio.analyzer.edit.EditHistory
import com.fieldaudio.analyzer.edit.EditedChannel
import com.fieldaudio.analyzer.edit.GainEdit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlin.coroutines.CoroutineContext


/**
 * 一个打开的文件。只在主线程调用其方法。
 *
 * 这个文件的所有后台工作（波形、时频图、FFT、保存）都在 [scope] 里运行。[close] 先取消 scope，
 * 等所有任务真正结束后才关闭文件句柄——否则正在读文件的线程会因通道被关闭而抛异常。
 * 每个声道有自己的增益历史；换声道时重建该声道的波形与时频图缓存。
 */
class FileSlot(
    val name: String,
    val info: AudioInfo,
    val reader: SampleReader,
    parentScope: CoroutineScope,
    specSettings: SpecSettings,
    onError: (Throwable) -> Unit,
    /** 来源说明，如 "MP3 解码"；普通 WAV / PCM 为 null。 */
    val sourceLabel: String? = null,
    val stereoSide: String? = null,
    private val onClose: () -> Unit,
) {
    private val job = SupervisorJob(parentScope.coroutineContext[Job])
    /** 本文件的后台任务作用域（主线程分发器，计算时自行切到 Default）。 */
    val scope = CoroutineScope(parentScope.coroutineContext + job + CoroutineExceptionHandler { _, e -> onError(e) })

    val frameCount: Long get() = info.frameCount
    val sampleRate: Int get() = info.sampleRate
    val durationSec: Double get() = frameCount.toDouble() / sampleRate
    val viewport = TimeViewport(info.frameCount)

    var channel by mutableIntStateOf(0)
        private set
    var selection by mutableStateOf<Selection?>(null)
    var cursorFrame by mutableLongStateOf(0L)
    /** 时频图的可见频率范围；null = 全频带。 */
    var freqRange by mutableStateOf<AxisRange?>(null)
    /** 对比结果的高亮框（本文件的帧）。 */
    var highlights by mutableStateOf<List<HighlightBox>>(emptyList())

    private val histories = HashMap<Int, EditHistory>()
    var history: EditHistory by mutableStateOf(histories.getOrPut(0) { EditHistory() })
        private set
    var edited: EditedChannel by mutableStateOf(EditedChannel(reader, 0, history))
        private set
    var waveform: MinMaxPyramid by mutableStateOf(MinMaxPyramid(edited, frameCount))
        private set
    /** 时频图引擎：只有文件显示且勾了时频图时才存在（见 [setSpecActive]），否则为 null 以释放内存。 */
    var spectrogram: SpectrogramEngine? by mutableStateOf(null)
        private set
    private var specSettings: SpecSettings = specSettings

    /** 增益或声道变化时 +1（FFT 重算、界面刷新）。 */
    var editVersion by mutableIntStateOf(0)
        private set
    /** 波形金字塔数据变化（建好、重算完）时 +1。只在主线程递增。 */
    var waveformVersion by mutableIntStateOf(0)
        private set

    // 每个波形一把锁：换声道后新波形的构建不必等旧波形的重算
    private var waveMutex = Mutex()
    private var waveJob: Job? = null

    init { startJobs() }

    private fun startJobs() {
        val wf = waveform; val lock = waveMutex
        waveJob = scope.launch {
            withContext(Dispatchers.Default) { lock.withLock { wf.build() } }
            waveformVersion++
        }
        spectrogram?.start()
    }

    /** 显示时创建并开始计算时频图；隐藏时停止并释放。 */
    fun setSpecActive(active: Boolean) {
        if (active && spectrogram == null) {
            spectrogram = SpectrogramEngine(edited, frameCount, sampleRate, specSettings, scope).also { it.start() }
        } else if (!active) {
            spectrogram?.cancel()
            spectrogram = null
        }
    }

    private fun bind(ch: Int) {
        val hadSpec = spectrogram != null
        spectrogram?.cancel()
        waveJob?.cancel()
        history = histories.getOrPut(ch) { EditHistory() }
        edited = EditedChannel(reader, ch, history)
        waveform = MinMaxPyramid(edited, frameCount)
        waveMutex = Mutex()
        spectrogram = if (hadSpec) SpectrogramEngine(edited, frameCount, sampleRate, specSettings, scope) else null
        startJobs()
    }

    fun selectChannel(ch: Int) {
        if (ch == channel || ch !in 0 until info.channels) return
        channel = ch
        bind(ch)
        editVersion++
    }

    fun setSpecSettings(s: SpecSettings) {
        if (s == specSettings) return
        specSettings = s
        val old = spectrogram ?: return
        old.cancel()
        spectrogram = SpectrogramEngine(edited, frameCount, sampleRate, s, scope).also { it.start() }
    }

    /** 对选区（没有选区时整个文件）加增益。 */
    fun applyGain(db: Float): GainEdit {
        val (s, e) = exportFrames()
        val g = GainEdit(s, e, db)
        history.push(g)
        afterEdit(g)
        return g
    }

    fun undo(): Boolean = history.undo()?.let { afterEdit(it); true } ?: false
    fun redo(): Boolean = history.redo()?.let { afterEdit(it); true } ?: false

    private fun afterEdit(e: GainEdit) {
        editVersion++
        val wf = waveform; val lock = waveMutex
        scope.launch {
            withContext(Dispatchers.Default) { lock.withLock { wf.rebuild(e.startFrame, e.endFrame) } }
            waveformVersion++
        }
        spectrogram?.invalidate(e.startFrame, e.endFrame)
    }

    fun exportFrames(): Pair<Long, Long> = exportRange(selection, frameCount)

    /**
     * 在本文件的 scope 里运行读文件的工作并等待结果：关闭文件时会等它结束再关句柄；
     * 调用方被取消（如视口变化）时同时取消这项工作，不堆积过时计算。
     */
    suspend fun <T> runInSlot(context: CoroutineContext = Dispatchers.Default, block: suspend CoroutineScope.() -> T): T {
        val d = scope.async(context, block = block)
        // 被取消时等它真正停下：调用方会复用传给它的缓冲区
        try { return d.await() } finally { withContext(NonCancellable) { d.cancelAndJoin() } }
    }

    /** 取消所有后台任务，等它们结束后在 IO 线程关闭文件。 */
    fun close() {
        spectrogram?.cancel()
        scope.cancel()
        CoroutineScope(Dispatchers.IO).launch {
            job.join()
            onClose()
        }
    }
}
