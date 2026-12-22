package com.fieldaudio.analyzer.dsp

/** 各色按相邻编号反差排列。释放某条后复用其编号，不改变其他曲线的颜色。 */
private val colors = intArrayOf(
    0xFF708D, 0x86EF72, 0xAC91FF, 0xFFE559, 0x4B99FF, 0xFF9149, 0x42F2BD, 0xF681EC,
    0xC9F54B, 0x75BDFF, 0xFF5151, 0xB7FFDA, 0xD28AFF, 0xEFA879, 0x49D75A, 0xFFF5D2,
    0xEE42AB, 0x41BAB5, 0xCBA347, 0xADBCFF, 0xFDADBE, 0x85C13A, 0xDC61FE, 0x60E3FF,
    0xD4C67A, 0xD65B67, 0x43AB78, 0xE6CCFF, 0xBEBFC4, 0x9895EE, 0xFFCF9C, 0xA1DACB
)

data class HeldSpectrum(val id: Int, val label: String, val spectrum: AvgSpectrum, val shown: Boolean = true) {
    val argb: Int get() = colors[id - 1] or (0xFF shl 24)
}

/** 仅保留频谱副本，不依赖原音频或文件编号。 */
class SpectrumHolds private constructor(val entries: List<HeldSpectrum>) {
    constructor() : this(emptyList())
    val free get() = colors.size - entries.size
    val visible = entries.filter { it.shown }
    fun add(label: String, s: AvgSpectrum): SpectrumHolds {
        val id = (1..colors.size).firstOrNull { n -> entries.none { it.id == n } } ?: return this
        val snapshot = AvgSpectrum(s.db.copyOf(), s.binHz, s.frames, s.n, s.window)
        return SpectrumHolds(entries + HeldSpectrum(id, label, snapshot))
    }
    fun remove(id: Int) = SpectrumHolds(entries.filterNot { it.id == id })
    fun toggle(id: Int) = SpectrumHolds(entries.map { if (it.id == id) it.copy(shown = !it.shown) else it })
}
