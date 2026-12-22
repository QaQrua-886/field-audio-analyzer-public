package com.fieldaudio.analyzer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.fieldaudio.analyzer.ui.FileId
import com.fieldaudio.analyzer.ui.PaletteArgb

/**
 * 仪器风深色配色。时频图（viridis）、波形和曲线在深底上对比最好，所以固定用深色。
 * A 文件 = 青色，B 文件 = 琥珀色，在所有视图（曲线、标签、按钮）里一致。
 */
object Palette {
    val Bg = Color(PaletteArgb.Bg)
    val Panel = Color(PaletteArgb.Panel)
    val PanelHi = Color(PaletteArgb.PanelHi)
    val PlotBg = Color(PaletteArgb.PlotBg)
    val Grid = Color(PaletteArgb.Grid)
    val GridStrong = Color(0x40FFFFFF)
    val Border = Color(PaletteArgb.Border)
    val Text = Color(PaletteArgb.Text)
    val TextDim = Color(PaletteArgb.TextDim)
    val A = Color(PaletteArgb.A)
    val B = Color(PaletteArgb.B)
    val Diff = Color(0xFFB28CFF)
    val Cursor = Color(PaletteArgb.Cursor)
    val Play = Color(PaletteArgb.Play)
    val Selection = Color(0xFF7FA8FF)

    /** 10 个文件的颜色（编号 1..10），前两个沿用原来的 A 青、B 琥珀。 */
    val Files = listOf(
        Color(0xFF38D7F0), Color(0xFFFFB547), Color(0xFF9B8CFF), Color(0xFF5EE08A), Color(0xFFFF7EB3),
        Color(0xFFF2E35B), Color(0xFF4D9BFF), Color(0xFFFF8A4C), Color(0xFF3FE0C5), Color(0xFFD0D6E2),
    )

    fun of(id: FileId) = Files[(id.n - 1).coerceIn(0, Files.size - 1)]
}

private val colors = darkColorScheme(
    primary = Palette.A,
    onPrimary = Color(0xFF00242B),
    primaryContainer = Color(0xFF0E3A45),
    onPrimaryContainer = Color(0xFFBDF3FF),
    secondary = Palette.B,
    onSecondary = Color(0xFF2B1A00),
    secondaryContainer = Color(0xFF45300A),
    onSecondaryContainer = Color(0xFFFFDDB0),
    tertiary = Palette.Selection,
    error = Palette.Cursor,
    background = Palette.Bg,
    onBackground = Palette.Text,
    surface = Palette.Panel,
    onSurface = Palette.Text,
    surfaceVariant = Palette.PanelHi,
    onSurfaceVariant = Palette.TextDim,
    surfaceContainer = Palette.Panel,
    surfaceContainerHigh = Palette.PanelHi,
    surfaceContainerHighest = Color(0xFF222B3E),
    surfaceContainerLow = Palette.Panel,
    outline = Color(0xFF3A4458),
    outlineVariant = Palette.Border,
)

private val base = Typography()
private val typography = Typography(
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium),
    labelMedium = base.labelMedium.copy(fontWeight = FontWeight.Medium),
    bodySmall = base.bodySmall.copy(lineHeight = 16.sp),
)

/** 读数用等宽字体，数值跳动时不抖动。 */
val ReadoutStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, color = Palette.Text)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
