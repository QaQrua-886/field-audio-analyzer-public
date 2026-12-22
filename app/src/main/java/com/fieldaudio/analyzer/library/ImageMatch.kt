package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.*
import java.io.*
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream
import kotlin.math.*
import org.json.JSONObject

/** 32 个对数频带 × 32 个时间段，正负差异分开。仅保存池化结果，避免整库图片常驻。 */
private const val SIDE = 32
private const val PIXELS = SIDE * SIDE
private const val IMAGE_MIN = 55
class ImagePattern(val cells: FloatArray, val maxHz: Double)
data class ImageMatch(val guess: TypeGuess?, val reason: String, val fileName: String? = null)

internal fun pattern(img: DiffImage): ImagePattern {
    val cells = FloatArray(2 * PIXELS)
    val span = ln(img.hiHz / img.loHz)
    for (r in 0 until img.rows) {
        val hz = img.loHz * exp((r + 0.5) * span / img.rows)
        if (hz < 20 || hz > 20000) continue
        val y = (SIDE * ln(hz / 20) / ln(1000.0)).toInt().coerceIn(0, SIDE - 1)
        for (c in 0 until img.cols) {
            val v = img.db[c * img.rows + r]
            if (!v.isFinite() || abs(v) <= 8f) continue
            val at = (if (v > 0) 0 else PIXELS) + y * SIDE + c * SIDE / img.cols
            cells[at] = maxOf(cells[at], minOf(60f, abs(v)) - 8f)
        }
    }
    return ImagePattern(cells, img.hiHz)
}

/** 连续值 Dice 相似度。容忍一格时间偏移，越界仍计入能量，避免边缘脉冲凭空消失。 */
internal fun imageScore(a: ImagePattern, b: ImagePattern): Int {
    val rows = (ln(minOf(a.maxHz, b.maxHz) / 20) / ln(1000.0) * SIDE).roundToInt().coerceIn(0, SIDE)
    var energy = 0.0
    val dot = DoubleArray(3)
    for (sign in 0..1) for (y in 0 until rows) for (x in 0 until SIDE) {
        val i = sign * PIXELS + y * SIDE + x
        val u = a.cells[i].toDouble(); val v = b.cells[i].toDouble()
        energy += u * u + v * v
        for (shift in -1..1) if (x + shift in 0 until SIDE) dot[shift + 1] += u * b.cells[i + shift]
    }
    return if (energy < 1.0) 0 else (200 * dot.max() / energy).roundToInt().coerceIn(0, 100)
}

internal fun matchImage(img: DiffImage?, samples: List<LibSample>): ImageMatch {
    if (img == null) return ImageMatch(null, "没有可用差异图，请检查对齐和重叠范围。")
    val query = pattern(img)
    if (query.cells.max() < 2f) return ImageMatch(null, "图中没有足够明显的差异纹理。")
    val scored = samples.mapNotNull { s -> s.image?.let { s to imageScore(query, it) } }.sortedByDescending { it.second }
    val best = scored.firstOrNull() ?: return ImageMatch(null, "库内暂无可用的标注差异图。")
    if (best.second < IMAGE_MIN) return ImageMatch(null, "未找到足够相似的图像，最高相似度 " + best.second + "%。")
    val type = best.first.labels.singleOrNull() ?: return ImageMatch(null, "最相似的图像有多个标签，需人工复核。")
    if (scored.any { type !in it.first.labels && best.second - it.second < 5 })
        return ImageMatch(null, "不同类型的图像得分接近，需人工复核。")
    val refs = scored.filter { type in it.first.labels && it.second >= IMAGE_MIN }.take(3).map { it.first.id }
    return ImageMatch(TypeGuess(type, best.second, refs, scored.count { type in it.first.labels } < FEW_SAMPLES),
        "", best.first.fileName)
}

fun matchReport(report: CompareReport, samples: List<LibSample>): MatchResult? {
    val features = matchDefects(defectFeatures(report), samples) ?: return null
    val img = if (report.alignment.reliable) report.diffImage else null
    return features.copy(image = matchImage(img, samples))
}

/** 只接受本库写出的 16 位灰度、单 IDAT、无过滤 PNG。校验长度与 CRC，受损图片不影响特征匹配。 */
internal fun readPattern(file: File, meta: JSONObject): ImagePattern {
    val w = meta.getInt("cols"); val h = meta.getInt("rows")
    val lo = meta.getDouble("loHz"); val hi = meta.getDouble("hiHz")
    require(w in 1..DIFF_IMAGE_MAX_COLS && h == DIFF_IMAGE_ROWS && lo > 0 && hi.isFinite() && hi > lo)
    val bytes = DataInputStream(file.inputStream().buffered()).use { input ->
        require(input.readLong() == 0x89504E470D0A1A0AuL.toLong())
        fun chunk(name: String, size: IntRange): ByteArray {
            val n = input.readInt()
            require(n in size)
            val type = ByteArray(4).also { input.readFully(it) }
            require(String(type, Charsets.US_ASCII) == name)
            val data = ByteArray(n).also { input.readFully(it) }
            val crc = CRC32().apply { update(type); update(data) }
            require(input.readInt() == crc.value.toInt())
            return data
        }
        val hdr = DataInputStream(chunk("IHDR", 13..13).inputStream())
        require(hdr.readInt() == w && hdr.readInt() == h && hdr.readUnsignedByte() == 16 && hdr.readInt() == 0)
        val packed = chunk("IDAT", 1..524288)
        chunk("IEND", 0..0)
        packed
    }
    val db = FloatArray(w * h)
    DataInputStream(InflaterInputStream(bytes.inputStream()).buffered()).use { input ->
        for (y in 0 until h) {
            require(input.readUnsignedByte() == 0)
            for (x in 0 until w) db[x * h + h - 1 - y] = input.readUnsignedShort() * 120f / 65535f - 60f
        }
        require(input.read() == -1)
    }
    return pattern(DiffImage(h, w, lo, hi, 0.0, 1.0, db))
}
