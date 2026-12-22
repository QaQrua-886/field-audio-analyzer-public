package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.library.NewSample
import java.io.File

/** 生成 <dir>/data（项目「演示」：3 个金样，库里底噪大 / 嗡声各 2 条）和 <dir>/ng 下的 NG 文件。仅手动检查界面用。 */
fun main(args: Array<String>) {
    val dir = File(args[0]).also { it.deleteRecursively(); it.mkdirs() }
    val wavDir = File(dir, "wav").also { it.mkdirs() }; val ngDir = File(dir, "ng").also { it.mkdirs() }
    val ws = Workspace(File(dir, "data")); val p = ws.projects.create("演示")
    for (s in 1L..3L) openWav(wav(wavDir, "ok$s.wav", sig = signal(s))).use { registerToProject(ws.projects, p.id, it, s, "g$s") }
    val ref = goldenRef(ws.projects, p.id)!!
    val noise = ws.library.createType(p.id, "底噪大"); val hum = ws.library.createType(p.id, "嗡声")
    for (i in 0 until 2) {
        for ((t, sig, n) in listOf(Triple(noise, signal(20L + i, noiseDb = -50.0), "noise_$i.wav"), Triple(hum, signal(30L + i, humDb = -40.0), "hum_$i.wav"))) {
            val rep = openWav(wav(wavDir, n, sig = sig)).use { analyze(ref, it, Sensitivity.MID) }
            ws.library.addSample(p.id, NewSample(setOf(t.id), "", n, "金样组（3 个）", 48000, null, rep), n.removeSuffix(".wav"), System.currentTimeMillis() + i)
        }
    }
    wav(ngDir, "noise_9.wav", sig = signal(29, noiseDb = -50.0)); wav(ngDir, "hum_9.wav", sig = signal(39, humDb = -40.0))
    wav(ngDir, "ok_9.wav", sig = signal(9)); wav(ngDir, "clip_9.wav") { t -> (signal(40)(t) * 4).coerceIn(-0.6, 0.6) }
    File(dir, "data/last-project.txt").writeText(p.id)
    println("demo ready: $dir")
}
