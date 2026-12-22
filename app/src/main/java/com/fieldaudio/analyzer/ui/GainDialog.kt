package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private const val MIN_DB = -40f
private const val MAX_DB = 40f

/** 增益对话框：输入 dB（−40..+40），说明作用范围，可试听（不写入修改记录）。 */
@Composable
fun GainDialog(
    scopeText: String,
    onPreview: (Float) -> Unit,
    onStopPreview: () -> Unit,
    onApply: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("6") }
    val db = text.replace('−', '-').toFloatOrNull()?.takeIf { it in MIN_DB..MAX_DB && it != 0f }

    AlertDialog(
        onDismissRequest = { onStopPreview(); onDismiss() },
        title = { Text("增益") },
        confirmButton = { TextButton(enabled = db != null, onClick = { onStopPreview(); db?.let(onApply) }) { Text("应用") } },
        dismissButton = { TextButton(onClick = { onStopPreview(); onDismiss() }) { Text("取消") } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("作用范围：$scopeText")
                OutlinedTextField(
                    text, { text = it.filter { c -> c.isDigit() || c == '.' || c == '-' || c == '−' } },
                    label = { Text("增益 (dB，−40 到 +40)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                    isError = db == null,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-20f, -6f, 6f, 20f).forEach { v ->
                        OutlinedButton(onClick = { text = "%+.0f".format(v).replace("+", "") }) { Text("%+.0f".format(v)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = db != null, onClick = { db?.let(onPreview) }) { Text("▶ 试听") }
                    OutlinedButton(onClick = onStopPreview) { Text("■ 停止") }
                }
                Text("可多次叠加，工具栏可撤销/重做；原文件不改动。", style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}
