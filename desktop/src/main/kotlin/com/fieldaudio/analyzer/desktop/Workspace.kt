package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.library.LibraryStore
import com.fieldaudio.analyzer.project.ProjectStore
import java.io.File

/** 电脑版数据：项目（含金样、缺陷库），目录结构与手机 filesDir/projects 相同。 */
class Workspace(val root: File) {
    init { root.mkdirs() }
    val projects = ProjectStore(root)
    val library = LibraryStore(projects)
}

/** 环境变量 FAA_DATA_DIR 优先（测试用）；否则 `%APPDATA%\FieldAudioAnalyzer\projects`；没有 APPDATA 时 `~/.field-audio-analyzer/projects`。 */
fun defaultDataDir(): File {
    System.getenv("FAA_DATA_DIR")?.takeIf { it.isNotBlank() }?.let { return File(it) }
    val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
    return if (appData != null) File(File(appData, "FieldAudioAnalyzer"), "projects")
    else File(File(System.getProperty("user.home"), ".field-audio-analyzer"), "projects")
}
