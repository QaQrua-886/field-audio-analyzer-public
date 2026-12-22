package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.library.*

@Composable
fun BandSettings(bands: DiagnosticBands, save: (DiagnosticBands) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Text("诊断频段 · " + bands.edges.joinToString(" / ") + " Hz", fontSize = 12.sp)
    }
    if (!open) return
    var fields by remember(bands) { mutableStateOf(bands.edges.map { it.toString() }) }
    val result = runCatching { DiagnosticBands(fields[0].toInt(), fields[1].toInt(), fields[2].toInt(), fields[3].toInt()) }.getOrNull()
    AlertDialog(onDismissRequest = { open = false }, title = { Text("本项目诊断频段") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("按频率从低到高填写，单位 Hz。只影响现场排查建议，原有样本仍可用。", fontSize = 13.sp)
                listOf("低频起点", "低频 / 中频分界", "中频 / 高频分界", "高频终点").forEachIndexed { i, title ->
                    OutlinedTextField(fields[i], { v -> fields = fields.toMutableList().also { it[i] = v.trim() } },
                        label = { Text(title) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (result == null) Text("请填写 20 到 20000 之间严格递增的整数", color = Color(PaletteArgb.Cursor))
                TextButton(onClick = { fields = DiagnosticBands().edges.map { it.toString() } }) { Text("恢复默认分界") }
            }
        }, confirmButton = { TextButton(enabled = result != null, onClick = { result?.let(save); open = false }) { Text("保存") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } })
}

@Composable
fun DiagnosticPanel(report: CompareReport, match: MatchResult?, bands: DiagnosticBands?) {
    val diagnosis = remember(report, match, bands) { diagnose(report, match, bands ?: DiagnosticBands()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("现场排查建议", fontSize = 14.sp, color = Color(PaletteArgb.Text), fontWeight = FontWeight.SemiBold)
        for (check in diagnosis.checks) {
            Text(check.band + " · " + check.evidence, color = Color(PaletteArgb.B), fontSize = 13.sp, lineHeight = 19.sp)
            Text(check.action, color = Color(PaletteArgb.Text), fontSize = 13.sp, lineHeight = 19.sp)
        }
        for (msg in diagnosis.caution) Text(msg, color = Color(PaletteArgb.TextDim), fontSize = 12.sp, lineHeight = 18.sp)
    }
}
