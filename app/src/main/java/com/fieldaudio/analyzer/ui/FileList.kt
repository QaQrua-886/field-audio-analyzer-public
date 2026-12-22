package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import com.fieldaudio.analyzer.ui.theme.Palette

/**
 * 文件列表：每行 = 颜色编号、文件名（点击设为当前文件）、格式信息、声道、显示勾选、基准星标、关闭。
 * 宽屏放在左侧栏，窄屏覆盖在工具栏下方。
 */
@Composable
fun FileListPanel(vm: AppViewModel, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val r = vm.roster
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Panel).padding(vertical = 6.dp)) {
        Text("已打开 ${r.entries.size}/$MAX_FILES　勾选 = 显示，★ = 对比基准", color = Palette.TextDim, fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            r.entries.forEach { e -> vm.slots[e.id]?.let { FileRow(vm, e, it, current = r.current == e.id, baseline = r.baseline == e.id) } }
        }
        Button(onClick = onOpen, enabled = r.freeSlots() > 0, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Palette.A, contentColor = Palette.Bg)) {
            Icon(AppIcons.Open, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("打开文件（可多选）")
        }
    }
}

@Composable
private fun FileRow(vm: AppViewModel, e: RosterEntry, s: FileSlot, current: Boolean, baseline: Boolean) {
    val c = Palette.of(e.id)
    Row(Modifier.fillMaxWidth().background(if (current) Palette.PanelHi else Palette.Panel).padding(start = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = e.shown, onCheckedChange = { vm.setShown(e.id, it) },
            colors = CheckboxDefaults.colors(checkedColor = c, uncheckedColor = c.copy(alpha = 0.6f), checkmarkColor = Palette.Bg))
        Column(Modifier.weight(1f).clickable(onClickLabel = "设为当前文件") { vm.setCurrent(e.id) }.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c))
                Text(" ${e.id.label}  ", color = c, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text((s.stereoSide?.plus(" · ") ?: "") + s.name, color = Palette.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
            }
            // 解码出的文件不显示位深（那是临时文件的格式，不是原文件的）
            Text("${"%.1f".format(s.sampleRate / 1000.0)} kHz · " + (s.sourceLabel ?: bitsLabel(s.info.format)) + " · ${fmtSec(s.durationSec)}",
                color = Palette.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ChannelPicker(vm, e.id, s)
        IconButton(onClick = { vm.setBaseline(e.id) }, modifier = Modifier.size(40.dp)) {
            Icon(if (baseline) AppIcons.Star else AppIcons.StarBorder, if (baseline) "对比基准" else "设为对比基准",
                Modifier.size(20.dp), tint = if (baseline) Palette.B else Palette.TextDim)
        }
        FileMenu(vm, e.id)
        IconButton(onClick = { vm.closeFile(e.id) }, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.Close, "关闭文件 ${e.id.label}", Modifier.size(18.dp), tint = Palette.TextDim)
        }
    }
}

/** 文件行的"⋯"菜单：登记为本项目金样（没有当前项目时禁用）。 */
@Composable
private fun FileMenu(vm: AppViewModel, id: FileId) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
            Icon(AppIcons.More, "文件 ${id.label} 的更多操作", Modifier.size(18.dp), tint = Palette.TextDim)
        }
        DropdownMenu(open, { open = false }, containerColor = Palette.PanelHi) {
            val p = vm.currentProject
            DropdownMenuItem(
                text = {
                    Column {
                        Text(if (vm.registering == id) "正在登记…" else "登记为本项目金样")
                        Text(p?.let { "项目：${it.name}" } ?: "先新建项目", color = Palette.TextDim, fontSize = 11.sp)
                    }
                },
                enabled = p != null && vm.registering == null,
                leadingIcon = { Icon(AppIcons.Star, null) },
                onClick = { open = false; vm.registerGolden(id) },
            )
        }
    }
}
