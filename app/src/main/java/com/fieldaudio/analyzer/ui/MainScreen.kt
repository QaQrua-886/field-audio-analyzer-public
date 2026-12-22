package com.fieldaudio.analyzer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.ui.theme.Palette
import kotlinx.coroutines.launch

/**
 * 主界面。工具栏 + 文件列表（宽屏左侧栏 / 窄屏覆盖面板）+ 显示区。
 * 按窗口宽度（≥ 600dp）而非设备类型切换布局（适配分屏）。
 */
@Composable
fun MainScreen(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val msg by vm.message.collectAsState()
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMessage() } }

    var showGain by remember { mutableStateOf(false) }
    var clipConfirm by remember { mutableStateOf<Pair<FileId, Long>?>(null) }
    var fileList by rememberSaveable { mutableStateOf(false) }
    val playPos by vm.player.positionFrame.collectAsState()
    val active = vm.roster.current

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.openMany(uris)
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        val id = vm.saveTarget
        if (uri != null && id != null) vm.save(id, uri)
    }
    val open: () -> Unit = { openLauncher.launch(arrayOf("*/*")) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportCurrentProject(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importProject(uri)
    }
    val onExport: () -> Unit = { exportLauncher.launch(vm.exportName()) }
    val onImport: () -> Unit = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
    val launchSave: (FileId) -> Unit = { id -> vm.saveTarget = id; saveLauncher.launch(vm.suggestedName(id)) }
    val startSave: (FileId) -> Unit = { id ->
        scope.launch {
            val clips = vm.clipCountForSave(id)
            if (clips < 0) return@launch // 出错或文件已关闭，提示已由 vm 给出
            if (clips > 0) clipConfirm = id to clips else launchSave(id)
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = Palette.Bg) { pad ->
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val guide = vm.guide
            if (guide != null) {
                androidx.activity.compose.BackHandler { guide.back(vm::closeGuide) }
                StarterGuide(guide, true, vm::closeGuide,
                    spectrum = { x, bank, update ->
                        SpectrumPairChart(bank, update, x.report.spectra, Palette.B, Palette.A, "OK", x.side)
                    },
                    difference = { map, findings -> DiffMapChart(map, findings, null) })
                return@BoxWithConstraints
            }
            val wide = maxWidth >= 600.dp
            Column(Modifier.fillMaxSize()) {
                Toolbar(vm, fileList, { fileList = !fileList }, open, onGain = { showGain = true }, onSave = startSave,
                    modules = { ModuleToggles(vm, wide) }, compact = !wide)
                if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.A, trackColor = Palette.PanelHi)
                vm.decoding?.let { (name, p) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("正在解码 $name  ${(p * 100).toInt()}%", color = Palette.TextDim, fontSize = 12.sp, maxLines = 1,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.cancelDecode() }) { Text("取消") }
                    }
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = Palette.A, trackColor = Palette.PanelHi)
                }
                Box(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxSize()) {
                        if (wide && fileList) FileListPanel(vm, open, Modifier.width(280.dp).fillMaxHeight().padding(start = 6.dp, top = 6.dp, bottom = 6.dp))
                        val projWide = wide && vm.projectPanel
                        val panelWide = wide && vm.comparePanel && !projWide
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            // 选中的是 FFT 发现时保留 FFT 图，跳转才看得见
                            ContentArea(vm, wide, playPos, open, hideFft = panelWide && vm.selectedFinding?.source != com.fieldaudio.analyzer.compare.Source.FFT)
                        }
                        if (panelWide) ComparePanel(vm, true, Modifier.width(380.dp).fillMaxHeight().padding(top = 6.dp, end = 6.dp, bottom = 6.dp))
                        if (projWide) ProjectPanel(vm, true, Modifier.width(380.dp).fillMaxHeight().padding(top = 6.dp, end = 6.dp, bottom = 6.dp), onExport, onImport)
                    }
                    if (!wide && vm.comparePanel) {
                        androidx.activity.compose.BackHandler { vm.comparePanel = false }
                        ComparePanel(vm, false, Modifier.fillMaxSize().background(Palette.Bg).padding(6.dp))
                    }
                    if (!wide && vm.projectPanel) {
                        androidx.activity.compose.BackHandler { vm.openProjectPanel(false) }
                        ProjectPanel(vm, false, Modifier.fillMaxSize().background(Palette.Bg).padding(6.dp), onExport, onImport)
                    }
                    if (!wide && fileList) {
                        Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(onClickLabel = "收起文件列表") { fileList = false })
                        FileListPanel(vm, open, Modifier.fillMaxWidth().fillMaxHeight(0.6f).padding(6.dp))
                    }
                }
            }
        }
    }

    vm.pendingPcm.firstOrNull()?.let { uri ->
        PcmDialog(uri, vm.pcmPrefs.load(), vm,
            onConfirm = { p -> vm.confirmPcm(uri, p) },
            onDismiss = { vm.skipPcm(uri) })
    }

    if (showGain) active?.let { vm.slots[it] }?.let { s ->
        val aid = active!!
        val scopeText = s.selection?.takeIf { it.hi > it.lo }?.let {
            "选区 ${fmtTime(it.lo, s.sampleRate)} – ${fmtTime(it.hi, s.sampleRate)}"
        } ?: "整个文件"
        GainDialog("文件 ${aid.label}，$scopeText",
            onPreview = { vm.previewGain(aid, it) },
            onStopPreview = { vm.stopPlayback() },
            onApply = { db -> showGain = false; vm.applyGain(aid, db) },
            onDismiss = { showGain = false })
    } ?: run { if (showGain) showGain = false }

    if (vm.colorDialog) ColorMapDialog(vm) { vm.colorDialog = false }
    ImportConflictDialog(vm)

    clipConfirm?.let { (id, n) ->
        AlertDialog(
            onDismissRequest = { clipConfirm = null },
            title = { Text("有削波") },
            text = { Text("有 $n 个采样点削波（超过满幅），保存后会被截到满幅。仍要保存？") },
            confirmButton = { TextButton(onClick = { clipConfirm = null; launchSave(id) }) { Text("仍要保存") } },
            dismissButton = { TextButton(onClick = { clipConfirm = null }) { Text("取消") } },
        )
    }
}

/** 圆角面板（图表卡片）。 */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Panel)) { content() }
}

/** 显示区：按 [layoutPlan] 摆放已显示文件的时间类模块和 FFT。 */
@Composable
private fun ContentArea(vm: AppViewModel, wide: Boolean, playPos: Long?, open: () -> Unit, hideFft: Boolean = false) {
    // 宽屏打开对比面板时，面板占 FFT 的位置（只剩 FFT 时仍显示 FFT）
    val m = if (hideFft && (vm.modules.wave || vm.modules.spec)) vm.modules.copy(fft = false) else vm.modules
    val shown = focusOrder(vm.roster.shownIds.filter { vm.slots[it] != null }, vm.focusPair)
    if (vm.slots.isEmpty() && (!m.fft || vm.holds.entries.isEmpty())) { Panel(Modifier.fillMaxSize().padding(6.dp)) { OpenHint(open, vm::startGuide, Modifier.fillMaxSize()) }; return }
    val pad = if (fillsWindow(m, shown)) 0.dp else 6.dp
    val fft = @Composable { mod: Modifier -> Panel(mod) { SpectrumView(vm, Modifier.fillMaxSize()) } }
    LaunchedEffect(shown.size >= 4 && m.time) { if (shown.size >= 4 && m.time) vm.notify("勾选的文件较多，图会比较挤") }
    when (val plan = layoutPlan(wide, m, shown)) {
        is LayoutPlan.SideBySide -> Row(Modifier.fillMaxSize().padding(pad)) {
            TimeRows(vm, plan.rows, playPos, Modifier.weight(1.5f).fillMaxHeight())
            if (plan.fft) fft(Modifier.weight(1f).fillMaxHeight().padding(start = 6.dp))
        }
        is LayoutPlan.Paged -> {
            var tab by rememberSaveable { mutableIntStateOf(0) }
            Column(Modifier.fillMaxSize()) {
                SegmentedTabs(listOf("图", "FFT 平均谱"), tab) { tab = it }
                Box(Modifier.fillMaxSize().padding(start = 6.dp, end = 6.dp, bottom = 6.dp)) {
                    if (tab == 0) TimeRows(vm, plan.rows, playPos, Modifier.fillMaxSize()) else fft(Modifier.fillMaxSize())
                }
            }
        }
        is LayoutPlan.RowsOnly -> TimeRows(vm, plan.rows, playPos, Modifier.fillMaxSize().padding(pad))
        LayoutPlan.FftOnly -> fft(Modifier.fillMaxSize().padding(pad))
        LayoutPlan.Empty -> Panel(Modifier.fillMaxSize().padding(6.dp)) { EmptyHint("在文件列表里勾选要显示的文件", Modifier.fillMaxSize()) }
    }
}

/** 已显示文件的时间类模块，每个文件一行；放不下最小高度时可纵向滚动。 */
@Composable
private fun TimeRows(vm: AppViewModel, rows: List<FileId>, playPos: Long?, modifier: Modifier) {
    val m = vm.modules
    val minH = minRowHeight(m)
    BoxWithConstraints(modifier) {
        val scroll = minH * rows.size + 6.dp * (rows.size - 1) > maxHeight
        val sc = rememberScrollState()
        LaunchedEffect(vm.jumpSeq) { if (vm.jumpSeq > 0) sc.scrollTo(0) }
        val col = if (scroll) Modifier.fillMaxWidth().verticalScroll(sc) else Modifier.fillMaxSize()
        Column(col) {
            rows.forEachIndexed { i, id ->
                if (i > 0) Spacer(Modifier.height(6.dp))
                val rowMod = if (scroll) Modifier.fillMaxWidth().height(minH) else Modifier.fillMaxWidth().weight(1f)
                SlotViews(vm, id, playPos.takeIf { vm.playing == id }, rowMod, wave = m.wave, spec = m.spec)
            }
        }
    }
}

/** 工具栏上的模块勾选：宽屏三个 chip，窄屏收进"视图"菜单。 */
@Composable
fun ModuleToggles(vm: AppViewModel, wide: Boolean) {
    val m = vm.modules
    val items = listOf(Triple(Module.WAVE, "波形", m.wave), Triple(Module.SPEC, "时频图", m.spec), Triple(Module.FFT, "FFT", m.fft))
    if (wide) {
        Row(Modifier.padding(end = 8.dp)) {
            items.forEach { (mod, label, on) ->
                FilterChip(selected = on, onClick = { vm.toggleModule(mod) }, label = { Text(label) },
                    modifier = Modifier.padding(horizontal = 2.dp),
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Palette.A.copy(alpha = 0.2f), selectedLabelColor = Palette.A))
            }
        }
    } else {
        ViewMenu(icon = AppIcons.Tune, description = "显示模块") {
            Header("显示模块")
            items.forEach { (mod, label, on) -> Choice(label, on, keepOpen = true) { vm.toggleModule(mod) } }
        }
    }
}

/** 窄屏顶部的分段切换。 */
@Composable
fun SegmentedTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).height(40.dp)
        .clip(RoundedCornerShape(10.dp)).background(Palette.Panel).padding(3.dp)) {
        labels.forEachIndexed { i, label ->
            val sel = i == selected
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                .background(if (sel) Palette.PanelHi else Color.Transparent)
                .selectable(selected = sel, role = Role.Tab, onClick = { onSelect(i) }),
                contentAlignment = Alignment.Center) {
                Text(label, color = if (sel) Palette.Text else Palette.TextDim, fontSize = 14.sp,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** 一个文件的波形 + 时频图（上下两张卡片，共用时间轴）；点任意图设为当前文件。 */
@Composable
fun SlotViews(vm: AppViewModel, id: FileId, playFrame: Long?, modifier: Modifier, wave: Boolean = true, spec: Boolean = true) {
    val slot = vm.slots[id] ?: return
    val select = Modifier.pointerInput(id) {
        awaitEachGesture { awaitFirstDown(requireUnconsumed = false); if (vm.roster.current != id) vm.setCurrent(id) }
    }
    Column(modifier.then(select)) {
        if (wave) Panel(Modifier.weight(if (spec) 1f else 1.5f).fillMaxWidth()) {
            WaveformView(slot, id, playFrame, onSelectionDone = { vm.setSelection(id, it) }, modifier = Modifier.fillMaxSize())
        }
        if (wave && spec) Spacer(Modifier.height(6.dp))
        if (spec) Panel(Modifier.weight(1.5f).fillMaxWidth()) {
            SpectrogramView(slot, vm.specDisplay, { vm.specDisplay = it }, vm.specSettings, { vm.updateSpecSettings(it) },
                playFrame, onSelectionDone = { vm.setSelection(id, it) }, modifier = Modifier.fillMaxSize(),
                onEditColors = { vm.colorDialog = true }, badge = id.takeIf { !wave })
        }
    }
}

@Composable
fun OpenHint(open: () -> Unit, guide: () -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Palette.A.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center) {
            Icon(AppIcons.Open, null, Modifier.size(30.dp), tint = Palette.A)
        }
        Spacer(Modifier.height(14.dp))
        Text("还没有打开文件", color = Palette.Text, style = MaterialTheme.typography.titleMedium)
        Text("可多选，最多 $MAX_FILES 个；支持 WAV、MP3、AAC、FLAC、OGG、Opus、裸 PCM", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 16.dp))
        Button(onClick = open, colors = ButtonDefaults.buttonColors(containerColor = Palette.A, contentColor = Palette.Bg)) {
            Text("打开文件")
        }
        TextButton(onClick = guide) { Text("新手引导") }
    }
}
