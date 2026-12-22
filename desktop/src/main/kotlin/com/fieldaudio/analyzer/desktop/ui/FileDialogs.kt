package com.fieldaudio.analyzer.desktop.ui

import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** 系统打开对话框（多选），只显示 [ext] 结尾的文件。 */
fun pickFiles(title: String, ext: String, multiple: Boolean = true): List<File> {
    val d = FileDialog(null as Frame?, title, FileDialog.LOAD)
    d.isMultipleMode = multiple
    d.setFilenameFilter { _, name -> name.lowercase().endsWith(ext) }
    d.file = "*$ext"
    d.isVisible = true
    return d.files?.toList().orEmpty()
}

/** 系统保存对话框；取消返回 null。 */
fun pickSaveFile(title: String, defaultName: String): File? {
    val d = FileDialog(null as Frame?, title, FileDialog.SAVE)
    d.file = defaultName
    d.isVisible = true
    val name = d.file ?: return null
    return File(d.directory, name)
}
