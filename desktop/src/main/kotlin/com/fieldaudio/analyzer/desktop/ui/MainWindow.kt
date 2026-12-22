package com.fieldaudio.analyzer.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.ui.StarterGuide
import com.fieldaudio.analyzer.desktop.AnalysisItem
import com.fieldaudio.analyzer.desktop.DesktopState
import com.fieldaudio.analyzer.desktop.ItemState
import kotlinx.coroutines.delay

/** 主界面：左栏项目、中栏文件、右栏结果；底部提示条。 */
@Composable
fun MainContent(s: DesktopState) {
    var libraryOpen by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf<List<AnalysisItem>?>(null) }
    val guide = s.guide
    // 保持工作区及懒列表挂载，避免退出引导和导入文件同一帧时重建列表。
    val workspace = if (guide == null) Modifier else Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {}
    val panel = Modifier.clip(RoundedCornerShape(10.dp)).background(Pal.Panel)
    Box(Modifier.fillMaxSize().background(Pal.Bg)) {
        Row(workspace.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProjectPane(s, onOpenLibrary = { libraryOpen = true }, modifier = panel.width(290.dp).fillMaxHeight())
            FilePane(s, onAddToLibrary = { adding = it }, modifier = panel.width(330.dp).fillMaxHeight())
            ResultPane(s, onAddToLibrary = { adding = it }, modifier = panel.weight(1f).fillMaxHeight())
        }
        s.message?.let { m ->
            LaunchedEffect(s.messageSeq) { delay(4000 + 1000L * (m.count { it == '\n' })); if (s.message == m) s.clearMessage() }
            Text(m, color = Pal.Text, fontSize = 13.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).widthIn(max = 560.dp)
                .clip(RoundedCornerShape(8.dp)).background(Pal.PanelHi).padding(horizontal = 16.dp, vertical = 10.dp))
        }
        if (guide != null) {
            Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
                StarterGuide(guide, false, s::closeGuide,
                    spectrum = { x, bank, update -> SpectrumPairChart(bank, update, x.report.spectra, "OK", x.side) },
                    difference = { map, findings -> DiffMapChart(map, findings, null) })
            }
        }
    }
    adding?.let { list ->
        val n = list.count { it.state == ItemState.DONE }
        LabelDialog(s, if (n > 1) "加入缺陷库（$n 个文件）" else "加入缺陷库", emptySet(), withNote = true) { labels, note ->
            adding = null
            if (labels != null) { s.addToLibrary(list, labels, note); list.forEach { it.checked = false } }
        }
    }
    if (libraryOpen && s.currentProject != null) LibraryWindow(s) { libraryOpen = false }
    ImportConflictDialog(s)
}
