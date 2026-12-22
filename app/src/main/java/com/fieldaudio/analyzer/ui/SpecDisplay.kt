package com.fieldaudio.analyzer.ui

/** 时频图显示设置，所有文件共用一份（对比时颜色刻度和色表一致）。 */
data class SpecDisplay(
    val floorDb: Float = -120f,
    val topDb: Float = 0f,
    val logFreq: Boolean = false,
    val colorMap: ColorMap = ColorMaps.Audition,
)
