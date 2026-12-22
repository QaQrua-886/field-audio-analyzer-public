package com.fieldaudio.analyzer.desktop.interop

import com.fieldaudio.analyzer.desktop.DesktopState
import com.fieldaudio.analyzer.desktop.ItemState
import com.fieldaudio.analyzer.desktop.Workspace
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.ui.guessText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * 仅开发检查用（手机 ↔ 电脑互导实测）：
 *  export <数据目录> <包.faproj.zip>          导出当前项目
 *  check  <包.faproj.zip> <NG 目录> <空工作目录> 导入包，按金样组分析 NG 目录下所有 WAV，打印结论和缺陷库匹配
 */
fun main(args: Array<String>): Unit = runBlocking<Unit> {
    System.setOut(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8"))
    suspend fun waitFor(what: String, cond: () -> Boolean) { var n = 0; while (!cond()) { delay(50); check(++n < 2400) { "timeout: $what" } } }
    when (args[0]) {
        "export" -> {
            val s = DesktopState(Workspace(File(args[1])), this)
            waitFor("project") { s.currentProject != null }
            val zip = File(args[2]); zip.delete()
            s.exportProject(zip); waitFor("export") { s.message?.startsWith("已导出") == true || s.message?.startsWith("导出失败") == true }
            println(s.message)
        }
        "check" -> {
            val s = DesktopState(Workspace(File(args[3])), this)
            s.importProject(File(args[1])); waitFor("import") { s.currentProject != null || s.message?.startsWith("导入失败") == true }
            val p = s.currentProject ?: error(s.message ?: "import failed")
            waitFor("library") { s.librarySamples.isNotEmpty() || p.goldens.isEmpty() }
            println("项目 ${p.name}：金样 ${s.goldenCount} 个，灵敏度 ${p.sensitivity}，缺陷库 ${s.librarySamples.size} 条，类型 ${s.libraryTypes.joinToString { it.name }}")
            s.addFiles(File(args[2]).listFiles { f -> f.extension.equals("wav", true) }!!.sortedBy { it.name })
            s.analyzeAll()
            waitFor("analysis") { s.progress == null && s.items.none { it.state == ItemState.QUEUED || it.state == ItemState.RUNNING } && s.items.filter { it.state == ItemState.DONE }.all { it.matchReady } }
            for (it in s.items) {
                val rep = it.report
                println("== ${it.file.name}：${rep?.conclusion?.verdict?.label ?: it.error}（vs ${it.baseName}）")
                val m = it.match
                when {
                    m == null -> println("   缺陷库还没有样本")
                    m.unknown -> println("   未见过的问题类型")
                }
                m?.guesses?.forEach { g -> println("   " + guessText(g, if (g.typeId == OK_TYPE) "正常（OK）" else s.typeName(g.typeId))) }
            }
        }
    }
    kotlin.system.exitProcess(0)
}
