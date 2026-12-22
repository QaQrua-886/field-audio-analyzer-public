package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.compare.DiffMap
import com.fieldaudio.analyzer.compare.Finding
import com.fieldaudio.analyzer.dsp.SpectrumHolds
import kotlinx.coroutines.*

class GuideState {
    var step by mutableIntStateOf(0)
    var channel by mutableIntStateOf(0)
    var holds by mutableStateOf(SpectrumHolds())
    val choices = mutableStateMapOf<Int, String>()
    fun back(close: () -> Unit) { if (step == 0) close() else step-- }
}

private val titles = listOf("从一个工位开始", "登记正常样品", "分声道对比 FFT", "看时频图，标记异常", "从特征到现场复测")
private val actions = listOf("打开样板项目", "分析双声道", "查看时频图", "查看排查建议", "完成引导")
private val cyan = Color(PaletteArgb.A)
private val gold = Color(PaletteArgb.B)
private val ink = Color(PaletteArgb.Text)
private val muted = Color(0xFFACB7CA)

@Composable
private fun Note(text: String, color: Color = muted) {
    Text(text, color = color, fontSize = 14.sp, lineHeight = 22.sp)
}

@Composable
private fun SampleRow(tag: String, title: String, detail: String, color: Color) {
    Row(Modifier.fillMaxWidth().background(Color(PaletteArgb.PanelHi), RoundedCornerShape(12.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(40.dp).background(color.copy(alpha = 0.12f), RoundedCornerShape(10.dp)), Alignment.Center) {
            Text(tag, color = color, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Note(detail)
        }
    }
}

/** 复用各端的正式图表。所有操作仅更新本次练习的状态。 */
@Composable
fun StarterGuide(
    state: GuideState, mobile: Boolean, close: () -> Unit,
    spectrum: @Composable (GuideChannel, SpectrumHolds, (SpectrumHolds) -> Unit) -> Unit,
    difference: @Composable (DiffMap, List<Finding>) -> Unit,
) {
    val step = state.step
    var examples by remember(state) { mutableStateOf<List<GuideChannel>?>(null) }
    var failed by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        try {
            examples = withContext(Dispatchers.Default) { guideDemo { ensureActive() } }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val x = examples?.get(state.channel)
    Box(Modifier.fillMaxSize().background(Color(PaletteArgb.Bg)), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 800.dp).fillMaxWidth().heightIn(max = 760.dp)
            .background(Color(PaletteArgb.Panel), RoundedCornerShape(18.dp)).padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("新手引导    " + (step + 1) + " / " + titles.size, color = cyan, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = close) { Text("退出引导", color = muted) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                titles.indices.forEach { i ->
                    Spacer(Modifier.weight(1f).height(4.dp).background(if (i <= step) cyan else Color(PaletteArgb.Grid), RoundedCornerShape(2.dp)))
                }
            }
            val scroll = remember(step) { androidx.compose.foundation.ScrollState(0) }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scroll).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Note("耳机产线   /   01 工位   ·   合成演示", cyan)
                Text(titles[step], color = ink, fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                when (step) {
                    0 -> {
                        Note("这次练习要找出左右声道各多了什么声音。无需准备 WAV，练习不会改变你的项目、金样或缺陷库。", ink)
                        SampleRow("OK", "OK.wav", "正常录音，用来建立参照", gold)
                        SampleRow("L/R", "测试.wav", "双声道录音，两个声道各有一处干扰", cyan)
                        Note(if (mobile) "实际操作时，在「项目与金样」点「新建项目」。窄屏可从工具栏的更多菜单进入。"
                            else "实际操作时，点左侧「新建」，按产品和工位命名。每个项目有独立的金样、诊断频段和缺陷库。")
                    }
                    1 -> {
                        Note("选一条确认合格的录音作为第一条金样。它决定后续对比的时间轴。测试信号、采样率、增益和装夹条件应保持一致。", ink)
                        SampleRow("OK", "OK.wav   ·   24 kHz", "1 秒底噪   /   3 秒扫频   /   1 秒底噪", gold)
                        Note(if (mobile) "打开 OK 文件，在文件列表点它右侧的「⋯」，选「登记为本项目金样」。再打开待测文件，点「对比」，选「金样组」。"
                            else "点左栏「登记金样…」选择 OK 文件。再点「添加 NG 文件…」导入待测 WAV，选择「金样组」并点「开始分析」。")
                        Note("导入双声道后会生成两条单声道 WAV。下面用模拟拆分后的左右声道分别与金样比较。", cyan)
                    }
                    else -> if (x != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            examples!!.forEachIndexed { index, item ->
                                FilterChip(selected = index == state.channel, onClick = { state.channel = index },
                                    label = { Text("测试_" + item.side + ".wav") })
                            }
                        }
                        when (step) {
                            2 -> {
                                Note("在「底噪段」点「＋NG」保持当前曲线，再切换声道。点 H 编号可隐藏或显示，最多保留 32 条。", ink)
                                spectrum(x, state.holds) { state.holds = it }
                                Note("留意 " + x.hz + " Hz 附近高于金样的尖峰。保持曲线只在本次练习中有效。", cyan)
                            }
                            3 -> {
                                Note("横轴是时间，纵轴是频率。找出比金样更响的横线，试着选出 " + x.side + " 声道的异常频段。", ink)
                                x.report.diffMap?.let { difference(it, x.report.findings) }
                                val answer = state.choices[state.channel]
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("低频", "中频", "高频").forEach { band ->
                                        FilterChip(selected = answer == band, onClick = { state.choices[state.channel] = band },
                                            label = { Text(band) })
                                    }
                                }
                                val hint = "本例分界为 250 Hz 和 4 kHz，可在项目中调整。"
                                when (answer) {
                                    null -> Note(hint)
                                    x.band -> Note("选对了，" + x.hz + " Hz 属于" + x.band + "。实际分析时，确认后点「加入缺陷库」并选择标签。", cyan)
                                    else -> Note("再看看 " + x.hz + " Hz 所在的位置。" + hint, gold)
                                }
                            }
                            else -> {
                                Note("下面是与两条已标注的合成参考录音比较的结果。相似度不能直接确定硬件故障。", ink)
                                Note(matchHeadline(x.match, true).orEmpty(), cyan)
                                Note(imageText(x.match) { it }, cyan)
                                DiagnosticPanel(x.report, x.match, null)
                                Note("正式使用时，先复测确认原因，再把样本和整改结果记入缺陷库。可随时从项目面板重开引导。")
                            }
                        }
                    } else if (failed) Note("演示分析未完成。请退出后从项目面板重新打开引导。", gold)
                    else { LinearProgressIndicator(Modifier.fillMaxWidth()); Note("正在本机比较合成录音…") }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { state.back(close) }) { Text(if (step == 0) "跳过" else "上一步") }
                Button(onClick = { if (step == titles.lastIndex) close() else state.step++ },
                    enabled = step < 2 || x != null) { Text(actions[step]) }
            }
        }
    }
}
