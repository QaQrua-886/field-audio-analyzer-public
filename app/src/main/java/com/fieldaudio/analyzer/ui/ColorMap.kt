package com.fieldaudio.analyzer.ui

/** 色标点：位置 0..1 与颜色（ARGB）。 */
data class ColorStop(val pos: Float, val argb: Int)

const val MIN_STOPS = 2
const val MAX_STOPS = 8

/** 时频图色表：色标点之间线性插值，生成 256 级查表。 */
data class ColorMap(val name: String, val stops: List<ColorStop>, val builtIn: Boolean = false) {

    val lut: IntArray by lazy {
        val s = stops.sortedBy { it.pos }
        IntArray(256) { i ->
            val t = i / 255f
            val hi = s.indexOfFirst { it.pos >= t }
            when {
                hi < 0 -> s.last().argb
                hi == 0 -> s.first().argb
                else -> {
                    val a = s[hi - 1]; val b = s[hi]
                    val f = if (b.pos > a.pos) (t - a.pos) / (b.pos - a.pos) else 1f
                    fun ch(sh: Int) = ((a.argb shr sh and 0xFF) + ((b.argb shr sh and 0xFF) - (a.argb shr sh and 0xFF)) * f + 0.5f).toInt()
                    (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
                }
            }
        }
    }

    /** NaN（无数据）返回 0（透明）。 */
    fun argb(db: Float, floorDb: Float, topDb: Float): Int {
        if (db.isNaN()) return 0
        val t = ((db - floorDb) / (topDb - floorDb)).coerceIn(0f, 1f)
        return lut[(t * 255 + 0.5f).toInt()]
    }

    fun withStop(s: ColorStop): ColorMap = if (stops.size >= MAX_STOPS) this else copy(stops = stops + s, builtIn = false)
    fun withoutStop(i: Int): ColorMap = if (stops.size <= MIN_STOPS || i !in stops.indices) this
        else copy(stops = stops.filterIndexed { k, _ -> k != i }, builtIn = false)
    fun moveStop(i: Int, pos: Float): ColorMap = if (i !in stops.indices) this
        else copy(stops = stops.mapIndexed { k, s -> if (k == i) s.copy(pos = pos.coerceIn(0f, 1f)) else s }, builtIn = false)
    fun recolor(i: Int, argb: Int): ColorMap = if (i !in stops.indices) this
        else copy(stops = stops.mapIndexed { k, s -> if (k == i) s.copy(argb = argb or (0xFF shl 24)) else s }, builtIn = false)
}

object ColorMaps {
    private fun map(name: String, vararg p: Pair<Float, Long>) =
        ColorMap(name, p.map { (pos, c) -> ColorStop(pos, c.toInt()) }, builtIn = true)

    val Audition = map("Audition", 0f to 0xFF000000, 0.15f to 0xFF0A0A50, 0.35f to 0xFF6A1B8A, 0.55f to 0xFFD0306A,
        0.75f to 0xFFFF8C1A, 0.9f to 0xFFFFE040, 1f to 0xFFFFFFFF)

    val presets: List<ColorMap> = listOf(
        Audition,
        map("彩虹", 0f to 0xFF000080, 0.2f to 0xFF0000FF, 0.4f to 0xFF00FFFF, 0.6f to 0xFF00FF00, 0.8f to 0xFFFFFF00, 1f to 0xFFFF0000),
        map("Viridis", 0f to 0xFF440154, 0.125f to 0xFF472C7A, 0.25f to 0xFF3B518B, 0.375f to 0xFF2C718E, 0.5f to 0xFF21908D,
            0.625f to 0xFF27AD81, 0.75f to 0xFF5CC863, 0.875f to 0xFFAADC32, 1f to 0xFFFDE725),
        map("灰度", 0f to 0xFF000000, 1f to 0xFFFFFFFF),
        map("反相灰度", 0f to 0xFFFFFFFF, 1f to 0xFF000000),
        map("热铁", 0f to 0xFF000000, 0.4f to 0xFFB00000, 0.75f to 0xFFFFB000, 1f to 0xFFFFFFFF),
    )
}

/** 序列化：`名称|pos:AARRGGBB;pos:AARRGGBB;...`。 */
fun encode(m: ColorMap): String =
    m.name.replace('|', ' ').replace(';', ' ') + "|" +
        m.stops.joinToString(";") { "%.4f:%08X".format(java.util.Locale.ROOT, it.pos, it.argb) }

/** 解析失败（格式错、色标点数不在 2..16）返回 null，不抛异常。 */
fun decodeColorMap(s: String): ColorMap? = runCatching {
    val bar = s.indexOf('|')
    if (bar <= 0) return null
    val stops = s.substring(bar + 1).split(';').map { part ->
        val (p, c) = part.split(':').also { require(it.size == 2) }
        require(c.length == 8)
        ColorStop(p.toFloat().coerceIn(0f, 1f), c.toLong(16).toInt())
    }
    if (stops.size !in MIN_STOPS..16) return null // 预设 Viridis 有 9 个点；编辑器新增仍限 MAX_STOPS
    ColorMap(s.substring(0, bar), stops)
}.getOrNull()
