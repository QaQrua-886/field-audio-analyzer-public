package com.fieldaudio.analyzer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import com.fieldaudio.analyzer.ui.theme.Palette
import com.fieldaudio.analyzer.ui.theme.ReadoutStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.log10

/** 读数条：等宽字体，字号用 sp，允许换行，系统字体放大时不截断。 */
@Composable
fun ReadoutBar(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = ReadoutStyle,
        softWrap = true,
        modifier = modifier.fillMaxWidth().background(Palette.Bg.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

fun fmtTime(frame: Long, rate: Int): String = fmtSec(frame.toDouble() / rate)

/** 秒，ms 精度；超过 60 s 显示 分:秒。 */
fun fmtSec(sec: Double): String {
    if (sec < 60) return "%.3f s".format(sec)
    val m = (sec / 60).toInt()
    return "%d:%06.3f".format(m, sec - m * 60)
}

fun fmtDbfs(v: Float): String {
    val a = abs(v)
    return if (a <= 0f) "−∞ dBFS" else "%.1f dBFS".format(20 * log10(a.toDouble()))
}

fun fmtHz(hz: Double): String = if (hz >= 1000) "%.3f kHz".format(hz / 1000) else "%.1f Hz".format(hz)
