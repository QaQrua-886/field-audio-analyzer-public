package com.fieldaudio.analyzer.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.desktop.AnalysisItem
import com.fieldaudio.analyzer.desktop.DesktopState
import com.fieldaudio.analyzer.desktop.ItemState

private fun stateColor(st: ItemState) = when (st) {
    ItemState.DONE -> Pal.Play; ItemState.FAILED -> Pal.Cursor; ItemState.RUNNING -> Pal.A; else -> Pal.TextDim
}

/** 中栏：添加 NG 文件、开始 / 取消分析、文件列表（勾选后批量加入缺陷库）。 */
@Composable
fun FilePane(s: DesktopState, onAddToLibrary: (List<AnalysisItem>) -> Unit, modifier: Modifier) {
    val running = s.progress != null
    Column(modifier.padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { pickFiles("选择要分析的 NG 文件（WAV）", ".wav").takeIf { it.isNotEmpty() }?.let { s.addFiles(it) } }) { Text("添加 NG 文件…") }
            if (running) Button(onClick = { s.cancel() }, colors = ButtonDefaults.buttonColors(containerColor = Pal.Cursor)) { Text("取消") }
            else Button(onClick = { s.analyzeAll() }, enabled = s.items.isNotEmpty()) { Text("开始分析") }
        }
        s.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = Pal.A, trackColor = Pal.PanelHi) }
        val checked = s.items.filter { it.checked }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("文件（${s.items.size}）", color = Pal.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (s.items.isNotEmpty()) TextButton(onClick = {
                val all = s.items.all { it.checked }; s.items.forEach { it.checked = !all }
            }) { Text(if (s.items.all { it.checked }) "全不选" else "全选", fontSize = 12.sp) }
        }
        if (s.items.isEmpty()) Text("点「添加 NG 文件…」或把 WAV 文件拖到窗口里。", color = Pal.TextDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(s.items, key = { it.file.absolutePath }) { item -> ItemRow(s, item) }
        }
        Button(onClick = { onAddToLibrary(checked) }, enabled = s.currentProject != null && checked.any { it.state == ItemState.DONE },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(if (s.currentProject == null) "加入缺陷库（先新建项目）" else "加入缺陷库（已选 ${checked.size} 个）")
        }
    }
}

@Composable
private fun ItemRow(s: DesktopState, item: AnalysisItem) {
    val sel = s.selected === item
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(8.dp)).background(if (sel) Pal.PanelHi else Color.Transparent)
        .clickable { s.selected = item }.padding(end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(item.checked, { item.checked = it })
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text((when (item.side) { 0 -> "左 · "; 1 -> "右 · "; else -> "" }) + item.name, color = Pal.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
            Text(oneLine(s, item), color = item.report?.takeIf { item.state == ItemState.DONE }?.let { verdictColor(it.conclusion.verdict) } ?: stateColor(item.state), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = { s.removeItem(item) }, enabled = item.state != ItemState.RUNNING) { Text("移除", fontSize = 11.sp, color = Pal.TextDim) }
    }
}
