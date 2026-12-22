package com.fieldaudio.analyzer.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fieldaudio.analyzer.audio.PcmParams
import com.fieldaudio.analyzer.audio.SampleFormat
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.log10

private val FORMAT_LABELS = linkedMapOf(
    SampleFormat.U8 to "8 bit 无符号",
    SampleFormat.S16 to "16 bit 整数",
    SampleFormat.S24_PACKED to "24 bit 紧凑（3 字节）",
    SampleFormat.S24_IN_32_LEFT to "24-in-32 左对齐",
    SampleFormat.S24_IN_32_RIGHT to "24-in-32 右对齐",
    SampleFormat.S32 to "32 bit 整数",
    SampleFormat.F32 to "32 bit 浮点",
)

fun formatLabel(f: SampleFormat) = FORMAT_LABELS.getValue(f)

/** 裸 PCM 参数框：实时显示按当前参数算出的时长和开头 0.5 s 波形预览。 */
@Composable
fun PcmDialog(uri: Uri, initial: PcmParams, vm: AppViewModel, onConfirm: (PcmParams) -> Unit, onDismiss: () -> Unit) {
    var rate by remember { mutableStateOf(initial.sampleRate.toString()) }
    var channels by remember { mutableStateOf(initial.channels.toString()) }
    var format by remember { mutableStateOf(initial.format) }
    var bigEndian by remember { mutableStateOf(initial.bigEndian) }
    var skip by remember { mutableStateOf(initial.headerSkip.toString()) }
    var fmtOpen by remember { mutableStateOf(false) }

    val params = run {
        val r = rate.toIntOrNull(); val c = channels.toIntOrNull(); val s = skip.toLongOrNull()
        if (r != null && r in 1000..1_000_000 && c != null && c in 1..64 && s != null && s >= 0)
            PcmParams(r, c, format, bigEndian, s) else null
    }
    var preview by remember { mutableStateOf<PcmPreview?>(null) }
    LaunchedEffect(params) {
        preview = null
        if (params == null) return@LaunchedEffect
        delay(150)
        preview = vm.pcmPreview(uri, params)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("PCM 参数") },
        confirmButton = { TextButton(enabled = params != null && (preview?.frameCount ?: 0) > 0, onClick = { params?.let(onConfirm) }) { Text("打开") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val num = KeyboardOptions(keyboardType = KeyboardType.Number)
                OutlinedTextField(rate, { rate = it.filter(Char::isDigit) }, label = { Text("采样率 (Hz)") }, keyboardOptions = num, singleLine = true)
                Column {
                    OutlinedButton(onClick = { fmtOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("采样格式：${formatLabel(format)}") }
                    DropdownMenu(fmtOpen, { fmtOpen = false }) {
                        FORMAT_LABELS.forEach { (f, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { format = f; fmtOpen = false }) }
                    }
                }
                OutlinedTextField(channels, { channels = it.filter(Char::isDigit) }, label = { Text("声道数（交错）") }, keyboardOptions = num, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("大端字节序", Modifier.weight(1f))
                    Switch(bigEndian, { bigEndian = it })
                }
                OutlinedTextField(skip, { skip = it.filter(Char::isDigit) }, label = { Text("跳过文件头字节数") }, keyboardOptions = num, singleLine = true)

                val p = preview
                when {
                    params == null -> Text("参数无效", color = MaterialTheme.colorScheme.error)
                    p == null -> Text("读取中…")
                    p.frameCount <= 0 -> Text("按此参数文件里没有完整的帧", color = MaterialTheme.colorScheme.error)
                    else -> {
                        val peak = p.samples.maxOfOrNull { abs(it) } ?: 0f
                        Text("时长 ${fmtSec(p.durationSec)}　开头 0.5 s 峰值 " +
                            (if (peak > 0) "%.1f dBFS".format(20 * log10(peak.toDouble())) else "−∞"))
                        Text("参数错时波形像噪声或电平明显不对", style = MaterialTheme.typography.bodySmall)
                        PreviewWave(p.samples)
                    }
                }
            }
        },
    )
}

@Composable
private fun PreviewWave(samples: FloatArray) {
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val w = size.width; val h = size.height; val mid = h / 2
        drawLine(grid, Offset(0f, mid), Offset(w, mid), 1f)
        if (samples.isEmpty()) return@Canvas
        val cols = w.toInt().coerceAtLeast(1)
        for (c in 0 until cols) {
            val a = (c.toLong() * samples.size / cols).toInt()
            val b = maxOf(a + 1, ((c + 1).toLong() * samples.size / cols).toInt()).coerceAtMost(samples.size)
            var mn = 1f; var mx = -1f
            for (i in a until b) { val v = samples[i].coerceIn(-1f, 1f); if (v < mn) mn = v; if (v > mx) mx = v }
            if (mn > mx) continue
            drawLine(color, Offset(c + 0.5f, mid - mx * mid), Offset(c + 0.5f, mid - mn * mid + 1f), 1f)
        }
    }
}
