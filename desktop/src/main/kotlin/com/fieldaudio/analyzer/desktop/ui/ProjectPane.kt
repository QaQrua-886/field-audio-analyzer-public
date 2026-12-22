package com.fieldaudio.analyzer.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.desktop.DesktopState
import com.fieldaudio.analyzer.desktop.RefMode
import com.fieldaudio.analyzer.project.GoldenMeta
import com.fieldaudio.analyzer.project.PROJECT_NAME_MAX
import com.fieldaudio.analyzer.project.Project

@Composable
fun SectionTitle(t: String) =
    Text(t, color = Pal.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 2.dp, top = 14.dp, bottom = 4.dp))

/** 两到三段的切换按钮。 */
@Composable
fun Segmented(labels: List<String>, selected: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Pal.PanelHi)) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) Pal.A.copy(alpha = 0.25f) else Pal.PanelHi)
                .clickable(enabled = enabled) { onSelect(i) }.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                Text(l, color = if (on) Pal.Text else Pal.TextDim, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

private sealed class PConfirm {
    class DeleteProject(val p: Project) : PConfirm()
    class DeleteGolden(val g: GoldenMeta) : PConfirm()
}

/** 左栏：项目、灵敏度、金样、参照、导出 / 导入、缺陷库入口。 */
@Composable
fun ProjectPane(s: DesktopState, onOpenLibrary: () -> Unit, modifier: Modifier) {
    var nameDialog by remember { mutableStateOf<Pair<String, Project?>?>(null) } // (标题, 改名的项目)
    var confirm by remember { mutableStateOf<PConfirm?>(null) }
    var menu by remember { mutableStateOf(false) }
    val cur = s.currentProject
    Column(modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            SectionTitle("项目")
            TextButton(onClick = s::startGuide) { Text("新手引导") }
        }
        Box {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(cur?.name ?: "无项目（用临时基准）", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(" ▾")
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("无项目（用临时基准）") }, onClick = { menu = false; s.switchProject(null) })
                s.projects.forEach { p -> DropdownMenuItem({ Text(p.name) }, onClick = { menu = false; s.switchProject(p.id) }) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextButton(onClick = { nameDialog = "新建项目" to null }) { Text("新建") }
            TextButton(onClick = { nameDialog = "重命名项目" to cur }, enabled = cur != null) { Text("改名") }
            TextButton(onClick = { cur?.let { confirm = PConfirm.DeleteProject(it) } }, enabled = cur != null) { Text("删除", color = if (cur != null) Pal.Cursor else Pal.TextDim) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextButton(onClick = { pickSaveFile("导出项目", (cur?.name ?: "项目").replace(Regex("""[\\/:*?"<>|]"""), "_") + ".faproj.zip")?.let { s.exportProject(it) } }, enabled = cur != null) { Text("导出项目…") }
            TextButton(onClick = { pickFiles("导入项目", ".zip", multiple = false).firstOrNull()?.let { s.importProject(it) } }) { Text("导入项目…") }
        }

        if (cur != null) com.fieldaudio.analyzer.ui.BandSettings(cur.bands, s::changeBands)
        SectionTitle("灵敏度" + if (cur != null) "（本项目）" else "")
        Segmented(Sensitivity.entries.map { it.label }, s.sensitivity.ordinal) { s.setSensitivity(Sensitivity.entries[it]) }

        if (cur != null) {
            SectionTitle("金样（${s.goldenCount} 个可用）")
            if (cur.goldens.isEmpty()) Text("还没有金样。登记几个正常样品（OK 的 WAV），第一个决定时间轴；之后分析默认用金样组。",
                color = Pal.TextDim, fontSize = 12.sp, lineHeight = 17.sp)
            val anchor = cur.goldens.firstOrNull { it.ok }?.id
            cur.goldens.forEach { g ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text((if (g.id == anchor) "⚓ " else "") + g.fileName, color = if (g.ok) Pal.Text else Pal.Cursor, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!g.ok) Text("需要重新登记（文件损坏或特征版本旧）", color = Pal.Cursor, fontSize = 11.sp)
                    }
                    TextButton(onClick = { confirm = PConfirm.DeleteGolden(g) }) { Text("删除", fontSize = 12.sp, color = Pal.TextDim) }
                }
            }
            Button(onClick = { pickFiles("选择 OK 的 WAV 登记为金样", ".wav").takeIf { it.isNotEmpty() }?.let { s.registerGoldens(it) } },
                enabled = !s.busy, modifier = Modifier.padding(top = 4.dp)) { Text(if (s.busy) "正在登记…" else "登记金样…") }
        }

        SectionTitle("参照")
        if (s.goldenCount > 0) Segmented(listOf("金样组（${s.goldenCount}）", "临时基准"), s.refMode.ordinal) { s.chooseRefMode(RefMode.entries[it]) }
        if (s.refMode == RefMode.BASELINE) {
            Text("临时基准：" + (s.baselineFile?.name ?: "未选择"), color = if (s.baselineFile == null) Pal.B else Pal.Text, fontSize = 13.sp,
                modifier = Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { pickFiles("选择一个 OK 的 WAV 作临时基准", ".wav", multiple = false).firstOrNull()?.let { s.chooseBaseline(it) } }) { Text("选择临时基准…") }
        }

        if (cur != null) {
            SectionTitle("缺陷库")
            OutlinedButton(onClick = onOpenLibrary, modifier = Modifier.fillMaxWidth()) { Text("缺陷库（${s.librarySamples.size} 条）· 管理") }
        }
        Spacer(Modifier.height(12.dp))
    }

    nameDialog?.let { (title, p) ->
        TextInputDialog(title, p?.name ?: "", "项目名", PROJECT_NAME_MAX) { n ->
            nameDialog = null
            if (n != null) { if (p == null) s.createProject(n) else s.renameProject(p.id, n) }
        }
    }
    confirm?.let { c ->
        val (title, text) = when (c) {
            is PConfirm.DeleteProject -> "删除项目" to "删除项目「${c.p.name}」及其金样和缺陷库？此操作不能撤销。"
            is PConfirm.DeleteGolden -> "删除金样" to "从本项目删除金样「${c.g.fileName}」？"
        }
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(title) }, text = { Text(text) },
            confirmButton = { TextButton(onClick = { confirm = null; when (c) { is PConfirm.DeleteProject -> s.deleteProject(c.p.id); is PConfirm.DeleteGolden -> s.removeGolden(c.g.id) } }) { Text("删除", color = Pal.Cursor) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
}

/** 输入一行文字；取消回调 null。 */
@Composable
fun TextInputDialog(title: String, initial: String, label: String, max: Int, onDone: (String?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = { onDone(null) }, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(max) }, singleLine = true, label = { Text(label) }) },
        confirmButton = { TextButton(onClick = { onDone(text) }, enabled = text.isNotBlank()) { Text("确定") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("取消") } })
}
