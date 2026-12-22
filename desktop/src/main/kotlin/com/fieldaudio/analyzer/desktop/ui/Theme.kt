package com.fieldaudio.analyzer.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.fieldaudio.analyzer.ui.PaletteArgb

/** 配色与手机共用 [PaletteArgb]。 */
object Pal {
    val Bg = Color(PaletteArgb.Bg)
    val Panel = Color(PaletteArgb.Panel)
    val PanelHi = Color(PaletteArgb.PanelHi)
    val PlotBg = Color(PaletteArgb.PlotBg)
    val Grid = Color(PaletteArgb.Grid)
    val Border = Color(PaletteArgb.Border)
    val Text = Color(PaletteArgb.Text)
    val TextDim = Color(PaletteArgb.TextDim)
    val A = Color(PaletteArgb.A)
    val B = Color(PaletteArgb.B)
    val Cursor = Color(PaletteArgb.Cursor)
    val Play = Color(PaletteArgb.Play)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Pal.A, onPrimary = Pal.Bg, secondary = Pal.B, background = Pal.Bg, onBackground = Pal.Text,
        surface = Pal.Panel, onSurface = Pal.Text, surfaceVariant = Pal.PanelHi, onSurfaceVariant = Pal.TextDim,
        surfaceContainerHigh = Pal.PanelHi, error = Pal.Cursor, outline = Pal.TextDim,
    ),
    content = content,
)
