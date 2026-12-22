package com.fieldaudio.analyzer.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import com.fieldaudio.analyzer.desktop.DesktopState
import com.fieldaudio.analyzer.library.DefectType
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.library.SampleRecord
import com.fieldaudio.analyzer.project.ImportMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TYPE_NAME_MAX = 20
private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

/**
 * 选类型（多选；OK 与其它类型互斥）+ 新建类型 + 可选备注；取消时 labels = null。
 * 新建的类型写入库后出现在列表里并自动勾上（同手机 LabelDialog）。
 */
@Composable
fun LabelDialog(s: DesktopState, title: String, initial: Set<String>, withNote: Boolean, onDone: (Set<String>?, String) -> Unit) {
    var sel by remember { mutableStateOf(initial) }
    var newName by remember { mutableStateOf("") }
    var pendingNew by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(s.libraryTypes, pendingNew) {
        val n = pendingNew ?: return@LaunchedEffect
        s.libraryTypes.firstOrNull { it.name == n }?.let { t -> sel = sel - OK_TYPE + t.id; pendingNew = null }
    }
    AlertDialog(
        onDismissRequest = { onDone(null, "") },
        title = { Text(title) },
        text = {
            Column(Modifier.widthIn(min = 360.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                s.libraryTypes.forEach { t ->
                    val on = t.id in sel
                    Row(Modifier.fillMaxWidth().clickable {
                        sel = when { on -> sel - t.id; t.id == OK_TYPE -> setOf(OK_TYPE); else -> sel - OK_TYPE + t.id }
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null); Text(t.name, fontSize = 14.sp)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it.take(TYPE_NAME_MAX) }, singleLine = true, label = { Text("新建类型") }, modifier = Modifier.weight(1f))
                    TextButton(onClick = { val n = newName.trim(); s.createType(n); pendingNew = n; newName = "" }, enabled = newName.isNotBlank()) { Text("添加") }
                }
                if (withNote) OutlinedTextField(note, { note = it.take(200) }, label = { Text("备注（可选）") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onDone(sel, note) }, enabled = sel.isNotEmpty()) { Text("确定") } },
        dismissButton = { TextButton(onClick = { onDone(null, "") }) { Text("取消") } },
    )
}

private sealed class LibAction {
    class Relabel(val r: SampleRecord) : LibAction()
    class DeleteSample(val r: SampleRecord) : LibAction()
    class Rename(val t: DefectType) : LibAction()
    class Merge(val t: DefectType) : LibAction()
    class ConfirmMerge(val from: DefectType, val into: DefectType, val used: Int) : LibAction()
    class DeleteType(val t: DefectType, val used: Int) : LibAction()
}

/** 缺陷库管理窗口（同手机 LibraryPanel）：按类型分组的样本；类型改名 / 合并 / 删除；样本改标签 / 删除。 */
@Composable
fun LibraryWindow(s: DesktopState, onClose: () -> Unit) {
    DialogWindow(onCloseRequest = onClose, title = "缺陷库 · ${s.currentProject?.name ?: ""}", state = rememberDialogState(width = 720.dp, height = 640.dp)) {
        AppTheme {
            var act by remember { mutableStateOf<LibAction?>(null) }
            val samples = s.librarySamples
            Column(Modifier.fillMaxSize().background(Pal.Panel).padding(12.dp)) {
                Text("缺陷库（${samples.size} 条）", color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (samples.isEmpty()) item {
                        Text("还没有样本。分析后在结果的「可能的问题」卡片点「加入缺陷库」，或在文件列表勾选多个文件一起加入。",
                            color = Pal.TextDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    for (t in s.libraryTypes) {
                        val inType = samples.filter { t.id in it.sample.labels }
                        item(key = "t-" + t.id) {
                            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${t.name}（${inType.size}）", color = Pal.TextDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                if (t.id != OK_TYPE) {
                                    TextButton(onClick = { act = LibAction.Rename(t) }) { Text("改名", fontSize = 12.sp) }
                                    TextButton(onClick = { act = LibAction.Merge(t) }) { Text("合并到…", fontSize = 12.sp) }
                                    TextButton(onClick = { act = LibAction.DeleteType(t, inType.size) }) { Text("删除", fontSize = 12.sp) }
                                }
                            }
                        }
                        items(inType, key = { t.id + "/" + it.sample.id }) { r ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { act = LibAction.Relabel(r) }.padding(start = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                    Text(r.ngName, color = Pal.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val info = listOfNotNull(dateFmt.format(Date(r.createdAt)),
                                        r.sample.labels.takeIf { it.size > 1 }?.joinToString("、") { s.typeName(it) }, r.note.takeIf { it.isNotBlank() }).joinToString(" · ")
                                    Text(info, color = Pal.TextDim, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (r.stale) Text("需要重算（特征版本旧，不参与匹配）", color = Pal.Cursor, fontSize = 11.sp)
                                }
                                TextButton(onClick = { act = LibAction.Relabel(r) }) { Text("改标签", fontSize = 12.sp) }
                                TextButton(onClick = { act = LibAction.DeleteSample(r) }) { Text("删除", fontSize = 12.sp, color = Pal.TextDim) }
                            }
                        }
                    }
                }
                Row { Spacer(Modifier.weight(1f)); TextButton(onClick = onClose) { Text("关闭") } }
            }
            when (val a = act) {
                null -> {}
                is LibAction.Relabel -> LabelDialog(s, "修改标签：${a.r.ngName}", a.r.sample.labels, withNote = false) { labels, _ ->
                    act = null; if (labels != null) s.relabelSample(a.r.sample.id, labels)
                }
                is LibAction.Rename -> TextInputDialog("类型改名", a.t.name, "类型名", TYPE_NAME_MAX) { n -> act = null; n?.let { s.renameType(a.t.id, it) } }
                is LibAction.Merge -> AlertDialog(onDismissRequest = { act = null }, title = { Text("把「${a.t.name}」合并到") },
                    text = {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            s.libraryTypes.filter { it.id != a.t.id }.forEach { t ->
                                Text(t.name, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable { act = LibAction.ConfirmMerge(a.t, t, samples.count { a.t.id in it.sample.labels }) }.padding(vertical = 10.dp))
                            }
                        }
                    },
                    confirmButton = {}, dismissButton = { TextButton(onClick = { act = null }) { Text("取消") } })
                is LibAction.ConfirmMerge -> AlertDialog(onDismissRequest = { act = null }, title = { Text("合并类型") },
                    text = { Text("把「${a.from.name}」合并到「${a.into.name}」？\n「${a.from.name}」的 ${a.used} 个样本会改标为「${a.into.name}」，「${a.from.name}」这个类型会被删除。此操作不能撤销。") },
                    confirmButton = { TextButton(onClick = { act = null; s.mergeTypes(a.from.id, a.into.id) }) { Text("合并", color = Pal.Cursor) } },
                    dismissButton = { TextButton(onClick = { act = null }) { Text("取消") } })
                is LibAction.DeleteType -> AlertDialog(onDismissRequest = { act = null }, title = { Text("删除类型") },
                    text = { Text(if (a.used > 0) "还有 ${a.used} 个样本使用「${a.t.name}」，请先改它们的标签或把这个类型合并到别的类型。" else "删除类型「${a.t.name}」？") },
                    confirmButton = { if (a.used == 0) TextButton(onClick = { act = null; s.deleteType(a.t.id) }) { Text("删除", color = Pal.Cursor) } },
                    dismissButton = { TextButton(onClick = { act = null }) { Text(if (a.used > 0) "知道了" else "取消") } })
                is LibAction.DeleteSample -> AlertDialog(onDismissRequest = { act = null }, title = { Text("删除样本") }, text = { Text("从缺陷库删除「${a.r.ngName}」？") },
                    confirmButton = { TextButton(onClick = { act = null; s.deleteSample(a.r.sample.id) }) { Text("删除", color = Pal.Cursor) } },
                    dismissButton = { TextButton(onClick = { act = null }) { Text("取消") } })
            }
        }
    }
}

/** 导入时已有同名项目：另存 / 合并 / 覆盖 / 取消（规则同手机）。 */
@Composable
fun ImportConflictDialog(s: DesktopState) {
    val c = s.pendingImport ?: return
    AlertDialog(onDismissRequest = { s.resolveImport(null) }, title = { Text("已有同名项目") },
        text = { Text("本机已有项目「${c.name}」。合并：加入包里新的金样和缺陷库样本，保留本机设置（两边第一个金样须相同）；覆盖：导入成功后删除本机项目；另存：作为新项目导入。") },
        confirmButton = {
            Row {
                TextButton(onClick = { s.resolveImport(ImportMode.NEW) }) { Text("另存") }
                TextButton(onClick = { s.resolveImport(ImportMode.MERGE) }) { Text("合并") }
                TextButton(onClick = { s.resolveImport(ImportMode.OVERWRITE) }) { Text("覆盖", color = Pal.Cursor) }
            }
        },
        dismissButton = { TextButton(onClick = { s.resolveImport(null) }) { Text("取消") } })
}
