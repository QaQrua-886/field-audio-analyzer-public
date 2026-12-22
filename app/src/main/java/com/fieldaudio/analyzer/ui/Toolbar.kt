package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.audio.SampleFormat
import com.fieldaudio.analyzer.ui.theme.Palette

/** 工具栏图标按钮：40dp 触摸区，带无障碍描述。 */
@Composable
private fun ToolIcon(icon: ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(42.dp),
        colors = IconButtonDefaults.iconButtonColors(contentColor = Palette.Text, disabledContentColor = Palette.TextDim.copy(alpha = 0.35f))) {
        Icon(icon, description, Modifier.size(22.dp))
    }
}

/** 工具栏上的药丸按钮（文件列表 / 打开）。 */
@Composable
private fun PillButton(icon: ImageVector, text: String, highlight: Boolean, onClick: () -> Unit) {
    val c = Palette.A
    Row(
        Modifier.padding(end = 6.dp).height(40.dp).clip(RoundedCornerShape(20.dp))
            .background(if (highlight) c.copy(alpha = 0.16f) else Palette.PanelHi)
            .border(1.dp, c.copy(alpha = if (highlight) 0.55f else 0.3f), RoundedCornerShape(20.dp))
            .clickable(onClickLabel = text, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = c)
        Spacer(Modifier.width(6.dp))
        Text(text, color = c, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
    }
}

/**
 * 工具栏：[文件 n/10][打开] 当前文件 … [模块] ▶/■ 增益 撤销 重做 保存。
 * 播放、增益、撤销、保存都作用于当前文件（roster.current）。
 */
@Composable
fun Toolbar(
    vm: AppViewModel,
    fileListOpen: Boolean,
    onToggleFileList: () -> Unit,
    onOpen: () -> Unit,
    onGain: () -> Unit,
    onSave: (FileId) -> Unit,
    modules: @Composable () -> Unit = {},
    /** 窄屏：药丸只显示图标 / 数字，增益、重做、保存收进"更多"菜单。 */
    compact: Boolean = false,
) {
    val active = vm.roster.current
    val slot = active?.let { vm.slots[it] }
    @Suppress("UNUSED_VARIABLE") val v = slot?.editVersion // 增益变化后刷新撤销/重做状态
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        PillButton(AppIcons.Menu, (if (compact) "" else "文件 ") + "${vm.roster.entries.size}/$MAX_FILES", fileListOpen, onToggleFileList)
        // 窄屏工具栏放不下项目药丸（会把对比 / 更多挤出屏幕），项目入口在"更多"菜单里
        if (!compact) PillButton(AppIcons.Star, projectPillText(vm.currentProject, false), vm.projectPanel) { vm.openProjectPanel(!vm.projectPanel) }
        if (compact) ToolIcon(AppIcons.Open, "打开文件", onClick = onOpen) else PillButton(AppIcons.Open, "打开", false, onOpen)
        if (compact && active != null) SlotBadge(active, Modifier.padding(start = 2.dp))
        if (!compact && active != null && slot != null) {
            SlotBadge(active, Modifier.padding(start = 4.dp))
            Text(slot.name, color = Palette.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(start = 6.dp, end = 6.dp))
        }
        Spacer(Modifier.weight(1f))
        val cmp = vm.compareProgress
        if (!compact) PillButton(AppIcons.Compare, cmp?.let { "对比 ${(it * 100).toInt()}%" } ?: "对比", vm.comparePanel) { vm.onCompareButton() }
        modules()
        val playing = active != null && vm.playing == active
        FilledIconButton(
            onClick = { if (playing) vm.stopPlayback() else active?.let { vm.play(it) } },
            enabled = slot != null || playing,
            modifier = Modifier.size(42.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (playing) Palette.Cursor else active?.let { Palette.of(it) } ?: Palette.A,
                contentColor = Palette.Bg, disabledContainerColor = Palette.PanelHi),
        ) { Icon(if (playing) AppIcons.Stop else AppIcons.Play, if (playing) "停止" else "播放", Modifier.size(22.dp)) }
        Spacer(Modifier.width(4.dp))
        if (compact) {
            Box(contentAlignment = Alignment.Center) {
                ToolIcon(AppIcons.Compare, if (cmp != null) "取消对比" else "对比") { vm.onCompareButton() }
                if (cmp != null) androidx.compose.material3.CircularProgressIndicator(progress = { cmp }, modifier = Modifier.size(36.dp),
                    color = Palette.A, strokeWidth = 2.dp, trackColor = Palette.PanelHi)
            }
            var more by remember { mutableStateOf(false) }
            Box {
                ToolIcon(AppIcons.More, "更多操作") { more = true }
                DropdownMenu(more, { more = false }, containerColor = Palette.PanelHi) {
                    DropdownMenuItem(text = { Text("项目：${projectPillText(vm.currentProject, false)}…") }, leadingIcon = { Icon(AppIcons.Star, null) },
                        onClick = { more = false; vm.openProjectPanel(true) })
                    DropdownMenuItem(text = { Text("撤销") }, enabled = slot?.history?.canUndo == true, leadingIcon = { Icon(AppIcons.Undo, null) },
                        onClick = { more = false; active?.let { vm.undo(it) } })
                    DropdownMenuItem(text = { Text("增益…") }, enabled = slot != null, leadingIcon = { Icon(AppIcons.Gain, null) },
                        onClick = { more = false; onGain() })
                    DropdownMenuItem(text = { Text("重做") }, enabled = slot?.history?.canRedo == true, leadingIcon = { Icon(AppIcons.Redo, null) },
                        onClick = { more = false; active?.let { vm.redo(it) } })
                    DropdownMenuItem(text = { Text("另存为 WAV…") }, enabled = slot != null && !vm.busy, leadingIcon = { Icon(AppIcons.Save, null) },
                        onClick = { more = false; active?.let(onSave) })
                }
            }
        } else {
            ToolIcon(AppIcons.Gain, "增益", enabled = slot != null, onClick = onGain)
            ToolIcon(AppIcons.Undo, "撤销", enabled = slot?.history?.canUndo == true) { active?.let { vm.undo(it) } }
            ToolIcon(AppIcons.Redo, "重做", enabled = slot?.history?.canRedo == true) { active?.let { vm.redo(it) } }
            ToolIcon(AppIcons.Save, "保存", enabled = slot != null && !vm.busy) { active?.let(onSave) }
        }
    }
}

@Composable
fun ChannelPicker(vm: AppViewModel, id: FileId, slot: FileSlot) {
    if (slot.info.channels <= 1) return
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.clip(RoundedCornerShape(6.dp)).background(Palette.PanelHi).clickable { open = true }
            .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Channel, null, Modifier.size(14.dp), tint = Palette.TextDim)
            Text(" 声道 ${slot.channel + 1}/${slot.info.channels} ▾", color = Palette.Text, fontSize = 12.sp)
        }
        DropdownMenu(open, { open = false }, containerColor = Palette.PanelHi) {
            for (c in 0 until slot.info.channels) {
                DropdownMenuItem(text = { Text("声道 ${c + 1}", color = if (c == slot.channel) Palette.of(id) else Palette.Text) },
                    leadingIcon = { RadioButton(selected = c == slot.channel, onClick = null) },
                    onClick = { vm.setChannel(id, c); open = false })
            }
        }
    }
}

fun bitsLabel(f: SampleFormat) = when (f) {
    SampleFormat.U8 -> "8 bit"
    SampleFormat.S16 -> "16 bit"
    SampleFormat.S24_PACKED -> "24 bit"
    SampleFormat.S24_IN_32_LEFT, SampleFormat.S24_IN_32_RIGHT -> "24 bit（32 位容器）"
    SampleFormat.S32 -> "32 bit"
    SampleFormat.F32 -> "32 bit 浮点"
}
