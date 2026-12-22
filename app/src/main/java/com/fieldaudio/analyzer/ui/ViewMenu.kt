package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.fieldaudio.analyzer.dsp.WindowType
import com.fieldaudio.analyzer.ui.theme.Palette

/** 绘图区上浮动的小图标按钮（半透明深底，图上也看得清）；触摸区 40dp。 */
@Composable
fun OverlayIconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier.size(40.dp)) {
        Box(Modifier.size(30.dp).background(Color(0xB30B0F17), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(18.dp), tint = Palette.Text)
        }
    }
}

/** 视图右上角的设置菜单。 */
@Composable
fun ViewMenu(modifier: Modifier = Modifier, icon: ImageVector = AppIcons.Tune, description: String = "视图设置",
             content: @Composable MenuScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OverlayIconButton(icon, description, { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Palette.PanelHi) {
            Column(Modifier.width(232.dp)) { MenuScope { open = false }.content() }
        }
    }
}

class MenuScope(val dismiss: () -> Unit)

@Composable
fun MenuScope.Header(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = Palette.TextDim,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp))
}

@Composable
fun MenuScope.Choice(text: String, selected: Boolean, keepOpen: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = if (selected) Palette.A else Palette.Text) },
        leadingIcon = { RadioButton(selected = selected, onClick = null) },
        onClick = { onClick(); if (!keepOpen) dismiss() },
    )
}

@Composable
fun MenuScope.Divider() = HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Palette.Border)

/** 一行"名称 值 [−][+]"，点按钮不关闭菜单。 */
@Composable
fun MenuScope.Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Palette.Text)
        StepButton("−", onMinus)
        Text(value, Modifier.width(64.dp).padding(horizontal = 4.dp), color = Palette.A,
            style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        StepButton("+", onPlus)
    }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(36.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Palette.Panel, contentColor = Palette.Text)) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** 一行可横向排列的小选项（FFT 长度等），点了不关菜单。 */
@Composable
fun MenuScope.ChipRow(options: List<Pair<String, Boolean>>, onPick: (Int) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { i, (label, sel) ->
            androidx.compose.material3.FilterChip(
                selected = sel, onClick = { onPick(i) }, label = { Text(label) },
                colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Palette.A.copy(alpha = 0.22f), selectedLabelColor = Palette.A,
                    labelColor = Palette.Text),
            )
        }
    }
}

@Composable
fun MenuScope.FftLengthChoices(options: List<Int>, current: Int, onPick: (Int) -> Unit) {
    Header("FFT 长度")
    ChipRow(options.map { it.toString() to (it == current) }) { onPick(options[it]) }
}

@Composable
fun MenuScope.WindowChoices(current: WindowType, onPick: (WindowType) -> Unit) {
    Header("窗函数")
    ChipRow(WindowType.entries.map { it.label to (it == current) }) { onPick(WindowType.entries[it]) }
}

/** 频率范围快捷项：null = 全频带。 */
val FREQ_PRESETS: List<Pair<String, Double?>> = listOf("全频带" to null, "0–200 Hz" to 200.0, "0–1 kHz" to 1000.0, "0–5 kHz" to 5000.0)

@Composable
fun MenuScope.FreqPresets(onPick: (Double?) -> Unit) {
    Header("频率范围（也可在图上纵向双指缩放）")
    ChipRow(FREQ_PRESETS.map { it.first to false }) { onPick(FREQ_PRESETS[it].second) }
}
