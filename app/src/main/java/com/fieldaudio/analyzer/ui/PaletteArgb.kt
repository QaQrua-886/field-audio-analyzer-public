package com.fieldaudio.analyzer.ui

/**
 * 手机和电脑共用的基础配色（ARGB）。手机 [com.fieldaudio.analyzer.ui.theme.Palette] 和电脑 `Pal` 都从这里取，
 * 改颜色只改这里。不能依赖 Android。
 */
object PaletteArgb {
    const val Bg = 0xFF0B0F17L
    const val Panel = 0xFF121826L
    const val PanelHi = 0xFF1A2233L
    const val PlotBg = 0xFF080B12L
    const val Grid = 0x22FFFFFFL
    const val Border = 0x1FFFFFFFL
    const val Text = 0xFFE6EAF2L
    const val TextDim = 0xFF8B95A8L
    const val A = 0xFF38D7F0L
    const val B = 0xFFFFB547L
    const val Cursor = 0xFFFF5C7AL
    const val Play = 0xFF7CF29AL
}
