package com.fieldaudio.analyzer.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.compare.ConclusionRow
import com.fieldaudio.analyzer.compare.Finding
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.Source
import com.fieldaudio.analyzer.compare.Verdict
import com.fieldaudio.analyzer.desktop.AnalysisItem
import com.fieldaudio.analyzer.desktop.DesktopState
import com.fieldaudio.analyzer.desktop.ItemState
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.ui.guessText
import com.fieldaudio.analyzer.ui.matchHeadline
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.Locale
import kotlin.math.abs

fun sourceLabel(s: Source) = when (s) { Source.FFT -> "FFT"; Source.TF -> "时频"; Source.WAVE -> "波形"; Source.ALIGN -> "对齐" }

fun verdictColor(v: Verdict) = when (v) { Verdict.SAME -> Pal.Play; Verdict.MINOR -> Pal.B; Verdict.DIFFERENT -> Pal.Cursor; Verdict.NONE -> Pal.TextDim }

/** 复制到剪贴板的结论（同手机：制表符分隔，粘贴到表格自动分列）。 */
fun conclusionText(item: AnalysisItem, r: CompareReport): String {
    val sb = StringBuilder("${item.name} vs ${item.baseName}\n${r.conclusion.text}\n")
    if (r.conclusion.rows.isNotEmpty()) {
        sb.append("\n问题类别\t位置\t差异\t来源\t条数\n")
        r.conclusion.rows.forEach { sb.append("${it.category}\t${it.where}\t${it.diff}\t${sourceLabel(it.source)}\t${it.count}\n") }
        sb.append("\n差异清单（前 10 条）\n")
    }
    r.findings.take(10).forEachIndexed { i, f -> sb.append("${i + 1}. [${sourceLabel(f.source)}] ${f.text}\n") }
    return sb.toString().trimEnd()
}

fun typeLabel(s: DesktopState, id: String) = if (id == OK_TYPE) "正常（OK）" else s.typeName(id)

/** 文件列表里的一句话：匹配结论第一行，否则对比结论。 */
fun oneLine(s: DesktopState, item: AnalysisItem): String = when (item.state) {
    ItemState.DONE -> {
        val rep = item.report!!
        val head = if (s.currentProject != null && item.matchReady) matchHeadline(item.match, true) { typeLabel(s, it) }?.lineSequence()?.first() else null
        listOfNotNull(rep.conclusion.verdict.label, head?.takeIf { it != "缺陷库还没有样本" }).joinToString(" · ")
    }
    ItemState.FAILED -> item.error ?: "失败"
    else -> if (item.preparing) "正在读取并分离声道…" else item.state.label
}

@Composable
private fun Card(modifier: Modifier = Modifier, border: Color = Pal.Border, bg: Color = Pal.PanelHi.copy(alpha = 0.5f), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(bg)
        .border(1.dp, border, RoundedCornerShape(10.dp)).padding(12.dp), content = content)

/** 右栏：选中文件的结论、可能的问题、对比图、差异清单。 */
@Composable
fun ResultPane(s: DesktopState, onAddToLibrary: (List<AnalysisItem>) -> Unit, modifier: Modifier) {
    val item = s.selected
    Column(modifier) {
        val rep = item?.report
        if (item == null || rep == null || item.state != ItemState.DONE) {
            Text(when {
                item == null -> "添加 NG 文件并开始分析后，在中间的列表里点一个文件查看结果"
                item.state == ItemState.FAILED -> "分析失败：${item.error ?: ""}"
                else -> "${item.name}：${item.state.label}"
            }, color = Pal.TextDim, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
            return@Column
        }
        var selFinding by remember(item, rep) { mutableStateOf<Finding?>(null) }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
            item { ConclusionCard(s, item, rep) }
            item { PossibleProblems(s, item, onAddToLibrary) }
            item { Card { com.fieldaudio.analyzer.ui.DiagnosticPanel(rep, item.match, s.currentProject?.bands) } }
            if (rep.diffMap != null || rep.spectra.isNotEmpty()) item {
                Card {
                    Text("对比图", color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    rep.diffMap?.let {
                        Text("时频差异（NG − 参照）", color = Pal.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
                        DiffMapChart(it, rep.findings, selFinding)
                    }
                    if (rep.spectra.isNotEmpty()) {
                        Text("FFT 平均谱", color = Pal.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                        SpectrumPairChart(s.holds, { s.holds = it }, rep.spectra, item.baseName, item.name)
                    }
                }
            }
            item { SummaryLine(rep, item.sensitivity ?: s.sensitivity) }
            if (rep.notes.isNotEmpty()) item { Column(Modifier.padding(vertical = 4.dp)) { rep.notes.forEach { Text("⚠ $it", color = Pal.B, fontSize = 12.sp) } } }
            item { Text("差异清单（点一条在差异图上框出）", color = Pal.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) }
            if (rep.findings.isEmpty()) item { Text("没有超出阈值的差异", color = Pal.TextDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)) }
            items(rep.findings) { f -> FindingRow(f, f === selFinding) { selFinding = if (selFinding === f) null else f } }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ConclusionCard(s: DesktopState, item: AnalysisItem, rep: CompareReport) {
    val c = verdictColor(rep.conclusion.verdict)
    Card(border = c.copy(alpha = 0.5f), bg = c.copy(alpha = 0.12f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(rep.conclusion.verdict.label, color = c, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(conclusionText(item, rep) + "\n\n" + com.fieldaudio.analyzer.ui.diagnosticText(rep, item.match, s.currentProject?.bands, s::typeName)), null) }) { Text("复制结论", color = c) }
        }
        Text("${item.name} vs ${item.baseName}", color = Pal.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        val rows = rep.conclusion.rows
        if (rows.isEmpty()) Text(rep.conclusion.text, color = Pal.Text, fontSize = 14.sp, lineHeight = 20.sp)
        else {
            ConclusionTable(rows, c)
            rep.conclusion.text.indexOf("注意：").takeIf { it >= 0 }?.let {
                Text(rep.conclusion.text.substring(it), color = Pal.B, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun ConclusionTable(rows: List<ConclusionRow>, accent: Color) {
    val w = listOf(1.2f, 2.4f, 0.9f, 0.6f)
    @Composable fun Line(cells: List<String>, header: Boolean, main: Boolean, bg: Color) {
        Row(Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            cells.forEachIndexed { i, t ->
                Text(t, color = when { header -> Pal.TextDim; main && i == 0 -> accent; else -> Pal.Text },
                    fontSize = if (header) 12.sp else 13.sp, fontWeight = if (main || header) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = if (i == 2) TextAlign.End else null, modifier = Modifier.weight(w[i]).padding(end = 6.dp))
            }
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).border(1.dp, Pal.Border, RoundedCornerShape(6.dp))) {
        Line(listOf("问题类别", "位置", "差异", "来源"), header = true, main = false, bg = Pal.PanelHi)
        rows.forEachIndexed { i, r ->
            Line(listOf(r.category + if (i == 0) "（主要）" else "", r.where, r.diff, sourceLabel(r.source)),
                header = false, main = i == 0, bg = if (i % 2 == 0) Color.Transparent else Color(0x0DFFFFFF))
        }
    }
}

@Composable
private fun PossibleProblems(s: DesktopState, item: AnalysisItem, onAddToLibrary: (List<AnalysisItem>) -> Unit) {
    var expanded by remember(item) { mutableStateOf(false) }
    val hasProject = s.currentProject != null
    val m = item.match
    Card(Modifier.clickable { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("可能的问题", color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (m != null && !expanded) Text("点击展开参考样本", color = Pal.TextDim, fontSize = 11.sp)
            TextButton(onClick = { onAddToLibrary(listOf(item)) }, enabled = hasProject) { Text("加入缺陷库") }
        }
        val head = when {
            !hasProject -> "先新建项目，才能把样本加入缺陷库并自动匹配"
            !item.matchReady -> "正在匹配…"
            else -> matchHeadline(m, true) { typeLabel(s, it) }
        }
        head?.let { Text(it, color = if (m?.unknown == true) Pal.B else Pal.Text, fontSize = 14.sp, lineHeight = 20.sp) }
        if (hasProject && item.matchReady && m != null && !m.unknown) m.guesses.drop(1).forEach { g ->
            Text(guessText(g, typeLabel(s, g.typeId)), color = Pal.TextDim, fontSize = 13.sp)
        }
        if (item.matchReady) Text(com.fieldaudio.analyzer.ui.imageText(m, s::typeName), color = Pal.A, fontSize = 13.sp, lineHeight = 19.sp)
        if (expanded && m != null) {
            if (m.closestDiffs.isNotEmpty()) {
                Text("与最近样本差别最大：", color = Pal.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                m.closestDiffs.forEach { (name, d) ->
                    Text(String.format(Locale.US, "· %s %+.1f（%s）", name, d, if (d > 0) "本次更大" else "本次更小"), color = Pal.TextDim, fontSize = 12.sp)
                }
            }
            val byId = s.librarySamples.associateBy { it.sample.id }
            m.guesses.flatMap { it.refs }.distinct().mapNotNull { byId[it] }.forEach { r ->
                Column(Modifier.padding(top = 6.dp)) {
                    Text("参考：${r.ngName} · ${r.sample.labels.joinToString("、") { typeLabel(s, it) }}", color = Pal.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    r.sample.summary.lines().filter { it.isNotBlank() }.take(3).forEach { Text("  $it", color = Pal.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

@Composable
private fun SummaryLine(rep: CompareReport, sens: Sensitivity) {
    val al = rep.alignment
    val parts = ArrayList<String>()
    parts += if (al.reliable) String.format(Locale.US, "延时 %+.1f ms", al.delaySec * 1000) else "未对齐"
    parts += "置信度 " + if (al.reliable) "高" else "低"
    rep.similarity?.let { parts += "整体相似度 ${(it.coerceIn(0f, 1f) * 100).toInt()}%" }
    parts += "重要 ${rep.findings.count { abs(it.deltaDb) >= sens.tfDb }} 条"
    Text(parts.joinToString(" · "), color = Pal.TextDim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp))
}

@Composable
private fun FindingRow(f: Finding, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(8.dp)).background(if (selected) Pal.PanelHi else Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(sourceLabel(f.source), color = Pal.A, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.widthIn(min = 36.dp).clip(RoundedCornerShape(4.dp)).background(Pal.A.copy(alpha = 0.12f)).padding(horizontal = 4.dp, vertical = 2.dp))
        Text(f.text, color = Pal.Text, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        Text(String.format(Locale.US, "%+.0f dB", f.deltaDb), color = if (f.deltaDb > 0) Pal.Cursor else Pal.B, fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.width(60.dp), textAlign = TextAlign.End)
    }
}
