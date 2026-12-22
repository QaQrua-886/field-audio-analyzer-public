package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import com.fieldaudio.analyzer.library.DefectType
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.library.SampleRecord
import com.fieldaudio.analyzer.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val libDateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

/** 结论卡下面的"可能的问题"：最像的类型 + 其余候选；点开看参考样本和差别最大的特征。右上"加入缺陷库"。 */
@Composable
fun PossibleProblemsCard(vm: AppViewModel, run: CompareRun) {
    var expanded by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val hasProject = vm.currentProject != null
    val m = run.match
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Palette.PanelHi.copy(alpha = 0.5f))
        .border(1.dp, Palette.Border, RoundedCornerShape(10.dp)).clickable(onClickLabel = "展开参考样本") { expanded = !expanded }.padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("可能的问题", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { adding = true }, enabled = hasProject) { Text("加入缺陷库") }
        }
        val head = when {
            !hasProject -> "先新建项目，才能把样本加入缺陷库并自动匹配"
            !run.matchReady -> "正在匹配…"
            else -> matchHeadline(m, true, vm::typeName)
        }
        head?.let { Text(it, color = if (m?.unknown == true) Palette.B else Palette.Text, fontSize = 13.sp, lineHeight = 18.sp) }
        if (hasProject && run.matchReady && m != null && !m.unknown) m.guesses.drop(1).forEach { g ->
            Text(guessText(g, if (g.typeId == OK_TYPE) "正常（OK）" else vm.typeName(g.typeId)), color = Palette.TextDim, fontSize = 12.sp, lineHeight = 17.sp)
        }
        if (run.matchReady) Text(imageText(m, vm::typeName), color = Palette.A, fontSize = 12.sp, lineHeight = 18.sp)
        if (expanded && m != null) {
            if (m.closestDiffs.isNotEmpty()) {
                Text("与最近样本差别最大：", color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                m.closestDiffs.forEach { (name, d) ->
                    Text(String.format(Locale.US, "· %s %+.1f（%s）", name, d, if (d > 0) "本次更大" else "本次更小"), color = Palette.TextDim, fontSize = 12.sp)
                }
            }
            val refs = m.guesses.flatMap { it.refs }.distinct()
            val byId = vm.librarySamples.associateBy { it.sample.id }
            refs.mapNotNull { byId[it] }.forEach { r ->
                Column(Modifier.padding(top = 6.dp)) {
                    Text("${r.ngName} · ${r.sample.labels.joinToString("、") { vm.typeName(it) }}", color = Palette.Text, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    r.sample.summary.lines().filter { it.isNotBlank() }.take(3).forEach {
                        Text("  $it", color = Palette.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    if (adding) LabelDialog(vm, "加入缺陷库", emptySet(), withNote = true) { labels, note ->
        adding = false
        if (labels != null) vm.addToLibrary(run, labels, note)
    }
}

/**
 * 选类型（多选；OK 与其它类型互斥）+ 新建类型 + 可选备注。取消时 labels = null。
 * 新建的类型立即写入库，出现在列表里并自动勾上。
 */
@Composable
fun LabelDialog(vm: AppViewModel, title: String, initial: Set<String>, withNote: Boolean, onDone: (Set<String>?, String) -> Unit) {
    var sel by remember { mutableStateOf(initial) }
    var newName by remember { mutableStateOf("") }
    var pendingNew by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    // 新建的类型刷新进列表后自动勾上
    pendingNew?.let { n -> vm.libraryTypes.firstOrNull { it.name == n }?.let { t -> sel = sel - OK_TYPE + t.id; pendingNew = null } }
    AlertDialog(
        onDismissRequest = { onDone(null, "") },
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                vm.libraryTypes.forEach { t ->
                    val on = t.id in sel
                    Row(Modifier.fillMaxWidth().clickable {
                        sel = when {
                            on -> sel - t.id
                            t.id == OK_TYPE -> setOf(OK_TYPE)
                            else -> sel - OK_TYPE + t.id
                        }
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null)
                        Text(t.name, fontSize = 14.sp)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it.take(TYPE_NAME_MAX) }, singleLine = true, label = { Text("新建类型") }, modifier = Modifier.weight(1f))
                    TextButton(onClick = { val n = newName.trim(); vm.createType(n); pendingNew = n; newName = "" }, enabled = newName.isNotBlank()) { Text("添加") }
                }
                if (withNote) OutlinedTextField(note, { note = it.take(200) }, label = { Text("备注（可选）") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onDone(sel, note) }, enabled = sel.isNotEmpty()) { Text("确定") } },
        dismissButton = { TextButton(onClick = { onDone(null, "") }) { Text("取消") } },
    )
}

private const val TYPE_NAME_MAX = 20

private sealed class LibAction {
    class Relabel(val r: SampleRecord) : LibAction()
    class DeleteSample(val r: SampleRecord) : LibAction()
    class Rename(val t: DefectType) : LibAction()
    class Merge(val t: DefectType) : LibAction()
    class DeleteType(val t: DefectType, val used: Int) : LibAction()
}

/** 缺陷库管理页（摆放同 [ProjectPanel]）：按类型分组的样本，类型改名 / 合并 / 删除，样本改标签 / 删除。 */
@Composable
fun LibraryPanel(vm: AppViewModel, wide: Boolean, modifier: Modifier) {
    androidx.activity.compose.BackHandler { vm.libraryPanel = false }
    var act by remember { mutableStateOf<LibAction?>(null) }
    val samples = vm.librarySamples
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Panel)) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.libraryPanel = false }) { Icon(AppIcons.Back, "返回项目页", tint = Palette.Text) }
            Text("缺陷库（${samples.size} 条）", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (wide) IconButton(onClick = { vm.libraryPanel = false; vm.openProjectPanel(false) }) { Icon(AppIcons.Close, "关闭", tint = Palette.TextDim) }
        }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            if (samples.isEmpty()) item {
                Text("还没有样本。对比后在结果的「可能的问题」卡片里点「加入缺陷库」，人工选择问题类型。",
                    color = Palette.TextDim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(4.dp))
            }
            for (t in vm.libraryTypes) {
                val inType = samples.filter { t.id in it.sample.labels }
                item(key = "t-" + t.id) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${t.name}（${inType.size}）", color = Palette.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f).padding(start = 4.dp))
                        if (t.id != OK_TYPE) {
                            TextButton(onClick = { act = LibAction.Rename(t) }) { Text("改名", fontSize = 12.sp) }
                            TextButton(onClick = { act = LibAction.Merge(t) }) { Text("合并到…", fontSize = 12.sp) }
                            TextButton(onClick = { act = LibAction.DeleteType(t, inType.size) }) { Text("删除", fontSize = 12.sp) }
                        }
                    }
                }
                items(inType, key = { t.id + "/" + it.sample.id }) { r -> SampleRow(vm, r, { act = LibAction.Relabel(r) }, { act = LibAction.DeleteSample(r) }) }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
    when (val a = act) {
        null -> {}
        is LibAction.Relabel -> LabelDialog(vm, "修改标签", a.r.sample.labels, withNote = false) { labels, _ ->
            act = null; if (labels != null) vm.relabelSample(a.r.sample.id, labels)
        }
        is LibAction.Rename -> NameDialog("类型改名", a.t.name, label = "类型名", max = TYPE_NAME_MAX) { n -> act = null; n?.let { vm.renameType(a.t.id, it) } }
        is LibAction.Merge -> AlertDialog(
            onDismissRequest = { act = null },
            title = { Text("把「${a.t.name}」合并到") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    vm.libraryTypes.filter { it.id != a.t.id }.forEach { t ->
                        Text(t.name, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable { act = null; vm.mergeTypes(a.t.id, t.id) }.padding(vertical = 10.dp))
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { act = null }) { Text("取消") } },
        )
        is LibAction.DeleteType -> AlertDialog(
            onDismissRequest = { act = null },
            title = { Text("删除类型") },
            text = { Text(if (a.used > 0) "还有 ${a.used} 个样本使用「${a.t.name}」，请先改它们的标签或把这个类型合并到别的类型。" else "删除类型「${a.t.name}」？") },
            confirmButton = {
                if (a.used == 0) TextButton(onClick = { act = null; vm.deleteType(a.t.id) }) { Text("删除", color = Palette.Cursor) }
            },
            dismissButton = { TextButton(onClick = { act = null }) { Text(if (a.used > 0) "知道了" else "取消") } },
        )
        is LibAction.DeleteSample -> AlertDialog(
            onDismissRequest = { act = null },
            title = { Text("删除样本") }, text = { Text("从缺陷库删除「${a.r.ngName}」？") },
            confirmButton = { TextButton(onClick = { act = null; vm.deleteSample(a.r.sample.id) }) { Text("删除", color = Palette.Cursor) } },
            dismissButton = { TextButton(onClick = { act = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SampleRow(vm: AppViewModel, r: SampleRecord, onRelabel: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "修改标签", onClick = onRelabel),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
            Text(r.ngName, color = Palette.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val info = listOfNotNull(libDateFmt.format(Date(r.createdAt)), r.sample.labels.takeIf { it.size > 1 }?.joinToString("、") { vm.typeName(it) },
                r.note.takeIf { it.isNotBlank() }).joinToString(" · ")
            Text(info, color = Palette.TextDim, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (r.stale) Text("需要重算（特征版本旧，不参与匹配）", color = Palette.Cursor, fontSize = 11.sp)
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.Close, "删除样本 ${r.ngName}", Modifier.size(18.dp), tint = Palette.TextDim)
        }
    }
}
