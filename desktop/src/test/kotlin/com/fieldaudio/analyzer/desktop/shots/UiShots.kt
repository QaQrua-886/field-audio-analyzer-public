package com.fieldaudio.analyzer.desktop.shots

import com.fieldaudio.analyzer.desktop.DesktopState
import com.fieldaudio.analyzer.desktop.ui.SpectrumPairChart
import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.SpectrumHolds
import com.fieldaudio.analyzer.desktop.ItemState
import com.fieldaudio.analyzer.desktop.RefMode
import com.fieldaudio.analyzer.desktop.Workspace

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.fieldaudio.analyzer.desktop.ui.AppTheme
import com.fieldaudio.analyzer.desktop.ui.MainContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * 仅开发检查用：在内存里渲染主界面（不弹窗、不抢焦点），按流程驱动 DesktopState 并把每一步存成 PNG。
 * 参数：<seedDemo 生成的目录> <输出目录>。会改动该目录下的数据（加库样本）。
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>): Unit = runBlocking<Unit> {
    val dir = File(args[0]); val out = File(args[1]).also { it.mkdirs() }
    val s = DesktopState(Workspace(File(dir, "data")), this)
    val scene = ImageComposeScene(1280, 770, Density(1f)) { AppTheme { MainContent(s) } }
    var t = 0L
    suspend fun shot(name: String) {
        repeat(3) { Snapshot.sendApplyNotifications(); scene.render(t); t += 16_000_000; delay(30) }
        File(out, "$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        println("shot $name")
    }
    suspend fun waitFor(what: String, cond: () -> Boolean) {
        var n = 0
        while (!cond()) { delay(50); check(++n < 1200) { "timeout: $what" } }
    }
    suspend fun analyzeAndWait() {
        s.analyzeAll(); waitFor("analysis") {
            s.progress == null && s.items.all { it.state != ItemState.QUEUED && it.state != ItemState.RUNNING } &&
                s.items.filter { it.state == ItemState.DONE }.all { it.matchReady }
        }
    }
    fun item(n: String) = s.items.first { it.file.name == n }

    waitFor("projects") { s.projects.isNotEmpty() && s.currentProjectId != null }
    waitFor("library") { s.libraryTypes.isNotEmpty() }
    s.startGuide()
    shot("guide-0")
    val guide = checkNotNull(s.guide)
    guide.step = 2
    repeat(12) { scene.render(t); t += 16_000_000; delay(80) }
    shot("guide-fft")
    guide.step = 3
    guide.channel = 1
    guide.choices[1] = "高频"
    shot("guide-label")
    guide.step = 4
    shot("guide-result")
    val narrow = ImageComposeScene(360, 680, Density(1f)) { AppTheme { MainContent(s) } }
    try {
        for (i in 0..4) {
            guide.step = i
            repeat(6) { Snapshot.sendApplyNotifications(); narrow.render(t); t += 16_000_000; delay(60) }
            File(out, "narrow-" + i + ".png").writeBytes(narrow.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    } finally { narrow.close() }
    s.closeGuide()
    // 同一帧切回工作区并加入文件，覆盖后台文件准备恰好结束的情况。
    s.addFiles(File(dir, "ng").listFiles()!!.sortedBy { it.name })
    shot("01_golden_queued")
    s.startGuide()
    shot("guide-reopen")
    s.closeGuide()
    shot("guide-restored")
    analyzeAndWait()
    for (n in listOf("noise_9", "hum_9", "ok_9", "clip_9")) { s.selected = item("$n.wav"); shot("02_$n") }

    // 保持曲线压力检查，使用不同电平的演示频谱。独立渲染，避免主窗口滚动位置影响截图。
    val pairs = item("hum_9.wav").report!!.spectra
    val src = pairs.first().ng
    var bank = SpectrumHolds()
    repeat(32) { i ->
        val spectrum = AvgSpectrum(FloatArray(src.db.size) { src.db[it] - 2f * i }, src.binHz, src.frames, src.n, src.window)
        bank = bank.add("频谱 " + i, spectrum)
    }
    val plot = ImageComposeScene(660, 360, Density(1f)) {
        AppTheme { SpectrumPairChart(bank, {}, pairs, "金样组", "hum_9.wav") }
    }
    try {
        repeat(3) { Snapshot.sendApplyNotifications(); plot.render(t); t += 16000000; delay(30) }
        File(out, "fft32.png").writeBytes(plot.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    } finally { plot.close() }

    // 训练：新建「削波」，把 clip_9 加进库，再看它被认出来
    s.createType("削波"); waitFor("type") { s.libraryTypes.any { it.name == "削波" } }
    s.addToLibrary(listOf(item("clip_9.wav")), setOf(s.libraryTypes.first { it.name == "削波" }.id), "")
    waitFor("rematch") { s.librarySamples.size == 5 && item("clip_9.wav").matchReady }
    s.selected = item("clip_9.wav"); shot("03_clip_labeled")

    // 临时基准
    s.chooseBaseline(File(dir, "wav/ok1.wav")); analyzeAndWait()
    s.selected = item("noise_9.wav"); shot("04_baseline_noise")
    s.items.forEach { it.checked = true }; shot("05_all_checked")

    // 不支持的文件
    val bad = File(out, "not_wav.wav").also { it.writeText("hello") }
    s.addFiles(listOf(bad)); s.chooseRefMode(RefMode.GOLDEN); analyzeAndWait()
    s.selected = item("not_wav.wav"); shot("06_bad_file"); bad.delete()

    s.switchProject(null); shot("07_no_project")
    scene.close()
    kotlin.system.exitProcess(0)
}
