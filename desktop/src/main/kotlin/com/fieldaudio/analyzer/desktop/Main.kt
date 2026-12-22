package com.fieldaudio.analyzer.desktop

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.fieldaudio.analyzer.desktop.ui.AppTheme
import com.fieldaudio.analyzer.desktop.ui.MainContent
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.io.File

fun main(args: Array<String>) = application {
    var appState: DesktopState? = null
    Window(onCloseRequest = { appState?.dispose(); exitApplication() }, title = "现场音频缺陷分析", state = rememberWindowState(width = 1280.dp, height = 800.dp)) {
        val scope = rememberCoroutineScope()
        val state = remember { DesktopState(Workspace(defaultDataDir()), scope) }.also { appState = it }
        remember {
            // 命令行 / 拖到 exe 上的 WAV = 添加 NG 文件
            args.map { File(it) }.filter { it.isFile && it.name.lowercase().endsWith(".wav") }.takeIf { it.isNotEmpty() }?.let { state.addFiles(it) }
            // 把 WAV 文件拖到窗口里 = 添加 NG 文件。注意：这会替换 Compose 自带的拖放处理（界面里没有别的拖放目标）
            window.dropTarget = object : DropTarget() {
                override fun drop(e: DropTargetDropEvent) {
                    if (state.guide != null || !e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) { e.rejectDrop(); return } // 拖进来的是文字等
                    e.acceptDrop(DnDConstants.ACTION_COPY)
                    var ok = false
                    try { val wavs = wavFilesFromDrop(e.transferable); if (wavs.isNotEmpty()) state.addFiles(wavs); ok = true }
                    finally { e.dropComplete(ok) }
                }
            }
        }
        AppTheme { MainContent(state) }
    }
}
