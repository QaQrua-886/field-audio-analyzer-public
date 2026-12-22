package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.project.GoldenMeta
import com.fieldaudio.analyzer.project.ImportMode
import com.fieldaudio.analyzer.project.Project
import com.fieldaudio.analyzer.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 等待确认的操作（删除项目 / 删除金样）。 */
private sealed class Confirm {
    class DeleteProject(val p: Project) : Confirm()
    class DeleteGolden(val g: GoldenMeta) : Confirm()
}

/**
 * 项目页：项目列表（单选切换、新建、重命名、删除）→ 当前项目的金样 → 灵敏度 → 导出 / 导入。
 * 摆放规则同 [ComparePanel]：宽屏右栏（右上 × 关闭），窄屏全屏（左上 ← 返回）。
 */
@Composable
fun ProjectPanel(vm: AppViewModel, wide: Boolean, modifier: Modifier, onExport: () -> Unit, onImport: () -> Unit) {
    var nameDialog by remember { mutableStateOf<Project?>(null) } // 重命名的项目
    var newDialog by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val cur = vm.currentProject
    if (cur != null && vm.libraryPanel) { LibraryPanel(vm, wide, modifier); return }
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Panel)) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!wide) IconButton(onClick = { vm.openProjectPanel(false) }) { Icon(AppIcons.Back, "返回图", tint = Palette.Text) }
            Text("项目与金样", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                modifier = Modifier.padding(start = if (wide) 10.dp else 0.dp).weight(1f))
            TextButton(onClick = { newDialog = true }) { Text("新建项目") }
            if (wide) IconButton(onClick = { vm.openProjectPanel(false) }) { Icon(AppIcons.Close, "关闭项目页", tint = Palette.TextDim) }
        }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    SectionTitle("项目")
                    TextButton(onClick = vm::startGuide) { Text("新手引导") }
                }
            }
            item { ProjectRow(null, selected = cur == null, onSelect = { vm.switchProject(null) }) }
            items(vm.projects, key = { it.id }) { p ->
                ProjectRow(p, selected = cur?.id == p.id, onSelect = { vm.switchProject(p.id) },
                    onRename = { nameDialog = p }, onDelete = { confirm = Confirm.DeleteProject(p) })
            }
            if (cur != null) {
                item { SectionTitle("金样（${cur.goldens.count { it.ok }} 个可用）") }
                if (cur.goldens.isEmpty()) item {
                    Text("还没有金样。在文件列表里点某个文件右侧的 ⋯ → 登记为本项目金样。第一个金样决定时间轴和有效信号 / 底噪分区。",
                        color = Palette.TextDim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(4.dp))
                }
                items(cur.goldens, key = { it.id }) { g ->
                    GoldenRow(g, anchor = g.id == cur.goldens.firstOrNull { it.ok }?.id) { confirm = Confirm.DeleteGolden(g) }
                }
                item { SectionTitle("缺陷库") }
                item {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "打开缺陷库") { vm.libraryPanel = true }
                        .padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("缺陷库（${vm.librarySamples.size} 条）", color = Palette.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("管理 ›", color = Palette.A, fontSize = 13.sp)
                    }
                }
                item { BandSettings(cur.bands, vm::changeBands) }
                item { SectionTitle("灵敏度（本项目）") }
                item { SegmentedTabs(Sensitivity.entries.map { it.label }, vm.sensitivity.ordinal) { vm.changeSensitivity(Sensitivity.entries[it]) } }
            } else item {
                Text("没有项目时，对比用文件列表里 ★ 标出的临时基准。新建项目后可以登记多个正常样品（金样），对比时 OK 之间的正常波动不再报成差异。",
                    color = Palette.TextDim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(4.dp))
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onExport, enabled = cur != null) { Text("导出当前项目…") }
                    TextButton(onClick = onImport) { Text("导入项目…") }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }

    if (newDialog) NameDialog("新建项目", "") { name -> newDialog = false; name?.let { vm.createProject(it) } }
    nameDialog?.let { p -> NameDialog("重命名项目", p.name) { name -> nameDialog = null; name?.let { vm.renameProject(p.id, it) } } }
    confirm?.let { c ->
        val (title, text) = when (c) {
            is Confirm.DeleteProject -> "删除项目" to "删除项目「${c.p.name}」及其 ${c.p.goldens.size} 个金样？此操作不能撤销。"
            is Confirm.DeleteGolden -> "删除金样" to "从本项目删除金样「${c.g.fileName}」？"
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) }, text = { Text(text) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    when (c) { is Confirm.DeleteProject -> vm.deleteProject(c.p.id); is Confirm.DeleteGolden -> vm.removeGolden(c.g.id) }
                }) { Text("删除", color = Palette.Cursor) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SectionTitle(t: String) {
    Text(t, color = Palette.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp))
}

@Composable
private fun ProjectRow(p: Project?, selected: Boolean, onSelect: () -> Unit, onRename: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (selected) Palette.PanelHi else Palette.Panel)
        .clickable(onClickLabel = "切换到此项目", onClick = onSelect).padding(end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(Modifier.weight(1f)) {
            Text(p?.name ?: "无项目（用临时基准）", color = Palette.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (p != null) Text("${p.goldens.count { it.ok }} 个金样 · 灵敏度${p.sensitivity.label}", color = Palette.TextDim, fontSize = 11.sp)
        }
        if (onRename != null) TextButton(onClick = onRename) { Text("重命名", fontSize = 12.sp) }
        if (onDelete != null) IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.Close, "删除项目 ${p?.name}", Modifier.size(18.dp), tint = Palette.TextDim)
        }
    }
}

private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

@Composable
private fun GoldenRow(g: GoldenMeta, anchor: Boolean, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text((if (anchor) "⚓ " else "") + g.fileName, color = if (g.ok) Palette.Text else Palette.Cursor, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (!g.ok) "需要重新登记（文件损坏或特征版本旧）"
                else "${"%.1f".format(g.rate / 1000.0)} kHz · ${fmtSec(g.durationSec)} · ${dateFmt.format(Date(g.addedAt))}",
                color = if (g.ok) Palette.TextDim else Palette.Cursor, fontSize = 11.sp, maxLines = 1)
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.Close, "删除金样 ${g.fileName}", Modifier.size(18.dp), tint = Palette.TextDim)
        }
    }
}

/** 输入项目名的对话框；取消时回调 null。 */
@Composable
fun NameDialog(title: String, initial: String, label: String = "项目名", max: Int = com.fieldaudio.analyzer.project.PROJECT_NAME_MAX, onDone: (String?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(max) }, singleLine = true, label = { Text(label) }) },
        confirmButton = { TextButton(onClick = { onDone(text) }, enabled = text.isNotBlank()) { Text("确定") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("取消") } },
    )
}

/** 工具栏上的项目药丸文字。 */
fun projectPillText(p: Project?, compact: Boolean): String {
    val name = p?.name ?: "无项目"
    return if (compact && name.length > 6) name.take(5) + "…" else name
}

/** 导入时已有同名项目：另存 / 合并 / 覆盖 / 取消。放在主界面，项目页关着也会弹出。 */
@Composable
fun ImportConflictDialog(vm: AppViewModel) {
    vm.pendingImport?.let { c ->
        AlertDialog(
            onDismissRequest = { vm.resolveImport(null) },
            title = { Text("已有同名项目") },
            text = { Text("本机已有项目「${c.name}」。合并：加入包里新的金样，保留本机设置（两边第一个金样须相同）；覆盖：导入成功后删除本机项目；另存：作为新项目导入。") },
            confirmButton = {
                Row {
                    TextButton(onClick = { vm.resolveImport(ImportMode.NEW) }) { Text("另存") }
                    TextButton(onClick = { vm.resolveImport(ImportMode.MERGE) }) { Text("合并") }
                    TextButton(onClick = { vm.resolveImport(ImportMode.OVERWRITE) }) { Text("覆盖", color = Palette.Cursor) }
                }
            },
            dismissButton = { TextButton(onClick = { vm.resolveImport(null) }) { Text("取消") } },
        )
    }
}
