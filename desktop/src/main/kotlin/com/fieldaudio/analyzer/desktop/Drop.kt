package com.fieldaudio.analyzer.desktop

import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File

/** 拖进窗口的东西里的 WAV 文件。 */
fun wavFilesFromDrop(t: Transferable): List<File> {
    if (!t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return emptyList() // 文字、网页链接等
    @Suppress("UNCHECKED_CAST")
    val files = try { (t.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().filterIsInstance<File>() } catch (_: Exception) { emptyList() }
    return files.filter { it.name.lowercase().endsWith(".wav") }
}
