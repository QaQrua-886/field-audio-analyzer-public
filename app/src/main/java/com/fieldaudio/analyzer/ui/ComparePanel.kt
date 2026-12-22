package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.compare.ConclusionRow
import com.fieldaudio.analyzer.compare.Finding
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.Verdict
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlin.math.abs

private fun verdictColor(v: Verdict) = when (v) {
    Verdict.SAME -> Palette.Play
    Verdict.MINOR -> Palette.B
    Verdict.DIFFERENT -> Palette.Cursor
    Verdict.NONE -> Palette.TextDim
}

/**
 * 对比结果面板：标签页（每个 NG）→ 结论卡 → 总结行 → 提示 → 灵敏度 / 叠加层 → 差异清单（点一条跳转）。
 * 宽屏放在右栏（右上 × 关闭），窄屏全屏覆盖（左上 ← 返回图）。
 */
@Composable
fun ComparePanel(vm: AppViewModel, wide: Boolean, modifier: Modifier) {
    val runs = vm.compareRuns
    val run = runs.getOrNull(vm.compareTab)
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Panel)) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!wide) IconButton(onClick = { vm.comparePanel = false }) { Icon(AppIcons.Back, "返回图", tint = Palette.Text) }
            Text("对比结果", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                modifier = Modifier.padding(start = if (wide) 10.dp else 0.dp).weight(1f))
            if (vm.compareProgress != null) TextButton(onClick = { vm.cancelCompare() }) { Text("取消") }
            else TextButton(onClick = { vm.startCompare() }) { Text("重新对比") }
            if (wide) IconButton(onClick = { vm.comparePanel = false }) { Icon(AppIcons.Close, "关闭对比结果", tint = Palette.TextDim) }
        }
        // 当前项目有金样时可在金样组 / 临时基准之间切换（切换后自动重算）
        if (vm.goldenCount > 0) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("参照", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp, end = 6.dp))
            Box(Modifier.weight(1f)) {
                SegmentedTabs(listOf("金样组（${vm.goldenCount}）", "临时基准"), vm.refMode.ordinal) { vm.chooseRefMode(RefMode.entries[it]) }
            }
        }
        vm.compareProgress?.let { p ->
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = Palette.A, trackColor = Palette.PanelHi)
        }
        // 标签页
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            runs.forEachIndexed { i, r ->
                val sel = i == vm.compareTab
                Row(Modifier.clip(RoundedCornerShape(16.dp)).background(if (sel) Palette.PanelHi else Color.Transparent)
                    .border(1.dp, if (sel) Palette.of(r.ngId).copy(alpha = 0.6f) else Palette.Border, RoundedCornerShape(16.dp))
                    .clickable(onClickLabel = "查看文件 ${r.ngId.label} 的结果") { vm.selectCompareTab(i) }
                    .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.of(r.ngId)))
                    val side = vm.slots[r.ngId]?.stereoSide.orEmpty()
                    Text(" " + r.ngId.label + side + " · ${r.state.label}", color = if (sel) Palette.Text else Palette.TextDim, fontSize = 13.sp)
                }
            }
        }
        val rep = run?.report
        if (run == null || rep == null) {
            Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.TopStart) {
                Text(when {
                    run == null -> "还没有对比结果"
                    run.state == RunState.FAILED -> "对比失败：${run.error ?: ""}"
                    else -> run.state.label
                }, color = Palette.TextDim, fontSize = 14.sp)
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            item { ConclusionCard(vm, run, rep) }
            item { PossibleProblemsCard(vm, run) }
            item { DiagnosticPanel(rep, run.match, vm.currentProject?.bands) }
            if (rep.diffMap != null || rep.spectra.isNotEmpty()) item { CompareImages(vm, run, rep, vm.selectedFinding) }
            item { SummaryLine(rep, vm.sensitivity) }
            if (rep.notes.isNotEmpty()) item {
                Column(Modifier.padding(vertical = 4.dp)) {
                    rep.notes.forEach { Text("⚠ $it", color = Palette.B, fontSize = 12.sp, lineHeight = 16.sp) }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("灵敏度", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp))
                    Box(Modifier.weight(1f)) {
                        SegmentedTabs(Sensitivity.entries.map { it.label }, vm.sensitivity.ordinal) { vm.changeSensitivity(Sensitivity.entries[it]) }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("差异叠加层（时频图上画出全部区域）", color = Palette.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(vm.showDiffOverlay, { vm.setOverlay(it) })
                }
            }
            if (rep.findings.isEmpty()) item {
                Text("没有超出阈值的差异", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
            }
            itemsIndexed(rep.findings) { _, f -> FindingRow(f, f === vm.selectedFinding) { vm.jumpTo(run.ngId, f); if (!wide) vm.comparePanel = false } }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ConclusionCard(vm: AppViewModel, run: CompareRun, rep: CompareReport) {
    val c = verdictColor(rep.conclusion.verdict)
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(c.copy(alpha = 0.12f))
        .border(1.dp, c.copy(alpha = 0.5f), RoundedCornerShape(10.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(rep.conclusion.verdict.label, color = c, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { clipboard.setText(AnnotatedString(conclusionClipboard(run) + "\n\n" + diagnosticText(rep, run.match, vm.currentProject?.bands, vm::typeName))) }) { Text("复制结论", color = c) }
        }
        Text("${run.ngName} vs ${run.baseName}", color = Palette.TextDim, fontSize = 12.sp, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        val rows = rep.conclusion.rows
        if (rows.isEmpty()) Text(rep.conclusion.text, color = Palette.Text, fontSize = 14.sp, lineHeight = 20.sp)
        else {
            ConclusionTable(rows, c)
            rep.conclusion.text.indexOf("注意：").takeIf { it >= 0 }?.let {
                Text(rep.conclusion.text.substring(it), color = Palette.B, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** 结论表格：问题类别 | 位置 | 差异 | 来源；第一行是主要问题。 */
@Composable
private fun ConclusionTable(rows: List<ConclusionRow>, accent: Color) {
    val w = listOf(1.15f, 2.1f, 0.85f, 0.6f)
    @Composable fun Line(cells: List<String>, header: Boolean, main: Boolean, bg: Color) {
        Row(Modifier.fillMaxWidth().background(bg).padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            cells.forEachIndexed { i, t ->
                Text(t, color = when { header -> Palette.TextDim; main && i == 0 -> accent; else -> Palette.Text },
                    fontSize = if (header) 11.sp else 12.sp, lineHeight = 16.sp,
                    fontWeight = if (main || header) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = if (i == 2) androidx.compose.ui.text.style.TextAlign.End else null,
                    modifier = Modifier.weight(w[i]).padding(end = 4.dp))
            }
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).border(1.dp, Palette.Border, RoundedCornerShape(6.dp))) {
        Line(listOf("问题类别", "位置", "差异", "来源"), header = true, main = false, bg = Palette.PanelHi)
        rows.forEachIndexed { i, r ->
            Line(listOf(r.category + if (i == 0) "（主要）" else "", r.where, r.diff, sourceLabel(r.source)),
                header = false, main = i == 0, bg = if (i % 2 == 0) Color.Transparent else Color(0x0DFFFFFF))
        }
    }
}

/** 对比图：时频差异图 + 平均谱叠加。 */
@Composable
private fun CompareImages(vm: AppViewModel, run: CompareRun, rep: CompareReport, selected: Finding?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Palette.PanelHi.copy(alpha = 0.5f)).padding(8.dp)) {
        Text("对比图", color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        rep.diffMap?.let {
            Text("时频差异（NG − 基准）", color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
            DiffMapChart(it, rep.findings, selected)
        }
        if (rep.spectra.isNotEmpty()) {
            Text("FFT 平均谱", color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            SpectrumPairChart(vm.holds, { vm.holds = it }, rep.spectra, run.baseId?.let { Palette.of(it) } ?: if (Palette.of(run.ngId) == Palette.B) Palette.A else Palette.B, Palette.of(run.ngId), run.baseName, run.ngName)
        }
    }
}

@Composable
private fun SummaryLine(rep: CompareReport, sens: Sensitivity) {
    val al = rep.alignment
    val parts = ArrayList<String>()
    parts += if (al.reliable) String.format(java.util.Locale.US, "延时 %+.1f ms", al.delaySec * 1000) else "未对齐"
    parts += "置信度 " + if (al.reliable) "高" else "低"
    rep.similarity?.let { parts += "整体相似度 ${(it.coerceIn(0f, 1f) * 100).toInt()}%" }
    parts += "重要 ${rep.findings.count { abs(it.deltaDb) >= sens.tfDb }} 条"
    Text(parts.joinToString(" · "), color = Palette.TextDim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp))
}

@Composable
private fun FindingRow(f: Finding, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp))
        .background(if (selected) Palette.PanelHi else Color.Transparent)
        .clickable(onClickLabel = "跳到这一处", onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(sourceLabel(f.source), color = Palette.A, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.widthIn(min = 34.dp).clip(RoundedCornerShape(4.dp)).background(Palette.A.copy(alpha = 0.12f))
                .padding(horizontal = 4.dp, vertical = 2.dp))
        Text(f.text, color = Palette.Text, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 3,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        val d = f.deltaDb
        Text(String.format(java.util.Locale.US, "%+.0f dB", d), color = if (d > 0) Palette.Cursor else Palette.B,
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(56.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}
