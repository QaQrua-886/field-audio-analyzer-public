package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.DiffImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.roundToInt

/** 差异图 dB 截断范围（PNG 编码与刻度说明共用）。 */
const val DIFF_PNG_DB_MIN = -60f
const val DIFF_PNG_DB_MAX = 60f

/** 16 位灰度 PNG（颜色类型 0，位深 16，每行过滤类型 0）。[px] 行优先、按无符号解释。 */
fun writeGray16Png(width: Int, height: Int, px: ShortArray, out: OutputStream) {
    require(width > 0 && height > 0 && px.size == width * height) { "像素数与尺寸不符" }
    val o = DataOutputStream(out)
    o.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))
    fun chunk(type: String, data: ByteArray) {
        val t = type.toByteArray(Charsets.US_ASCII)
        o.writeInt(data.size); o.write(t); o.write(data)
        val crc = CRC32(); crc.update(t); crc.update(data); o.writeInt(crc.value.toInt())
    }
    val hdr = ByteArrayOutputStream().also { b ->
        DataOutputStream(b).apply { writeInt(width); writeInt(height); writeByte(16); writeByte(0); writeByte(0); writeByte(0); writeByte(0) }
    }.toByteArray()
    chunk("IHDR", hdr)
    val raw = ByteArrayOutputStream()
    DeflaterOutputStream(raw, Deflater(Deflater.BEST_COMPRESSION)).use { z ->
        val row = ByteArray(1 + width * 2)
        for (y in 0 until height) {
            row[0] = 0
            for (x in 0 until width) {
                val v = px[y * width + x].toInt()
                row[1 + 2 * x] = (v shr 8).toByte(); row[2 + 2 * x] = v.toByte()
            }
            z.write(row)
        }
    }
    chunk("IDAT", raw.toByteArray())
    chunk("IEND", ByteArray(0))
    o.flush()
}

/**
 * 差异图 → 像素（宽 = cols，高 = rows）。图像第 0 行 = 最高频（看图时低频在下）。
 * dB 截到 ±60，编码 round((d + 60) / 120 × 65535)；没有数据（NaN）= 32768（0 dB）。
 */
fun diffImagePixels(img: DiffImage): ShortArray = ShortArray(img.rows * img.cols) { i ->
    val y = i / img.cols; val x = i % img.cols
    val d = img.db[x * img.rows + (img.rows - 1 - y)]
    val v = if (d.isNaN()) 32768 else ((d.coerceIn(DIFF_PNG_DB_MIN, DIFF_PNG_DB_MAX) - DIFF_PNG_DB_MIN) / (DIFF_PNG_DB_MAX - DIFF_PNG_DB_MIN) * 65535f).roundToInt()
    v.toShort()
}
