package com.fieldaudio.analyzer.compare

import com.fieldaudio.analyzer.dsp.AvgSpectrum
import com.fieldaudio.analyzer.dsp.WindowType
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** 金样特征版本：特征算法改动后加 1，旧金样标"需要重新登记"。 */
const val FEATURE_VERSION = 1

private const val MAGIC = 0x46414744 // "FAGD"
private const val FORMAT = 1

/**
 * 一个登记过的金样（只存指纹，不存音频）。[fp] 已在锚点时间轴上；锚点自己 [delayToAnchorSec] = 0。
 * [env] 是本金样自己时间轴上的整段 [ENV_HOP_SEC] 包络（对齐用）。
 */
class Golden(
    val id: String, val fileName: String, val addedAt: Long, val rate: Int, val channel: Int, val fftN: Int,
    val featureVersion: Int, val durationSec: Double, val delayToAnchorSec: Double, val env: FloatArray, val fp: Fingerprint,
)

/** 金样文件头（不读数据部分）。 */
class GoldenHeader(val id: String, val fileName: String, val addedAt: Long, val rate: Int, val channel: Int, val fftN: Int, val featureVersion: Int)

fun writeGolden(g: Golden, out: OutputStream) {
    val o = DataOutputStream(BufferedOutputStream(out, 1 shl 16))
    o.writeInt(MAGIC); o.writeInt(FORMAT)
    o.writeUTF(g.id); o.writeUTF(g.fileName); o.writeLong(g.addedAt)
    o.writeInt(g.rate); o.writeInt(g.channel); o.writeInt(g.fftN); o.writeInt(g.featureVersion)
    o.writeDouble(g.durationSec); o.writeDouble(g.delayToAnchorSec)
    writeFloats(o, g.env)
    val fp = g.fp
    o.writeInt(fp.rate); o.writeDouble(fp.startSec); o.writeDouble(fp.endSec)
    o.writeFloat(fp.partition.floorDb); writeRanges(o, fp.partition.active); writeRanges(o, fp.partition.noise)
    val gr = fp.grid
    o.writeInt(gr.rows); o.writeInt(gr.cols)
    writeDoubles(o, gr.bandEdgesHz); writeDoubles(o, gr.colTimesSec)
    o.writeInt(gr.db.size)
    for (v in gr.db) o.writeShort(if (v.isNaN()) Short.MIN_VALUE.toInt() else Math.round(v * 100.0).coerceIn(-32767L, 32767L).toInt())
    writeSpec(o, fp.activeSpec); writeSpec(o, fp.noiseSpec)
    val w = fp.wave
    o.writeFloat(w.rmsDb); o.writeFloat(w.peakDb); o.writeLong(w.clipCount)
    writeRanges(o, w.dropouts); writeDoubles(o, w.impulses.toDoubleArray())
    o.writeInt(MAGIC) // 结尾标记：截断的文件读不到它
    o.flush()
}

private fun readHeader(i: DataInputStream): GoldenHeader {
    if (i.readInt() != MAGIC || i.readInt() != FORMAT) throw IOException("金样文件已损坏")
    return GoldenHeader(i.readUTF(), i.readUTF(), i.readLong(), i.readInt(), i.readInt(), i.readInt(), i.readInt())
}

/** 只读文件头（列项目时用，不读整个文件）。损坏抛 [IOException]。 */
fun readGoldenHeader(input: InputStream): GoldenHeader = wrap { readHeader(DataInputStream(BufferedInputStream(input))) }

fun readGolden(input: InputStream): Golden = wrap {
    val i = DataInputStream(BufferedInputStream(input, 1 shl 16))
    val h = readHeader(i)
    val dur = i.readDouble(); val delay = i.readDouble()
    val env = readFloats(i)
    val rate = i.readInt(); val s = i.readDouble(); val e = i.readDouble()
    val part = Partition(i.readFloat(), readRanges(i), readRanges(i))
    val rows = i.readInt(); val cols = i.readInt()
    val edges = readDoubles(i); val times = readDoubles(i)
    val n = i.readInt()
    if (rows < 0 || cols < 0 || n.toLong() != rows.toLong() * cols) throw IOException("金样文件已损坏")
    val db = FloatArray(n) { val v = i.readShort(); if (v == Short.MIN_VALUE) Float.NaN else v / 100f }
    val act = readSpec(i); val noi = readSpec(i)
    val wave = WaveStats(i.readFloat(), i.readFloat(), i.readLong(), readRanges(i), readDoubles(i).toList())
    if (i.readInt() != MAGIC) throw IOException("金样文件已损坏")
    Golden(h.id, h.fileName, h.addedAt, h.rate, h.channel, h.fftN, h.featureVersion, dur, delay, env,
        Fingerprint(rate, s, e, part, TfGrid(rows, cols, edges, times, db), act, noi, wave))
}

/** 格式错误（数组长度异常、枚举名不对、截断）一律报"已损坏"。 */
private inline fun <T> wrap(f: () -> T): T = try { f() } catch (e: IOException) {
    if (e.message == "金样文件已损坏") throw e else throw IOException("金样文件已损坏", e)
} catch (e: RuntimeException) { throw IOException("金样文件已损坏", e) } catch (e: OutOfMemoryError) { throw IOException("金样文件已损坏", e) }

private fun len(i: DataInputStream): Int = i.readInt().also { if (it < 0 || it > 50_000_000) throw IOException("金样文件已损坏") }
private fun writeFloats(o: DataOutputStream, a: FloatArray) { o.writeInt(a.size); for (v in a) o.writeFloat(v) }
private fun readFloats(i: DataInputStream) = FloatArray(len(i)) { i.readFloat() }
private fun writeDoubles(o: DataOutputStream, a: DoubleArray) { o.writeInt(a.size); for (v in a) o.writeDouble(v) }
private fun readDoubles(i: DataInputStream) = DoubleArray(len(i)) { i.readDouble() }
private fun writeRanges(o: DataOutputStream, l: List<TimeRange>) { o.writeInt(l.size); for (r in l) { o.writeDouble(r.startSec); o.writeDouble(r.endSec) } }
private fun readRanges(i: DataInputStream) = List(len(i)) { TimeRange(i.readDouble(), i.readDouble()) }
private fun writeSpec(o: DataOutputStream, s: AvgSpectrum?) {
    o.writeBoolean(s != null)
    if (s == null) return
    writeFloats(o, s.db); o.writeDouble(s.binHz); o.writeInt(s.frames); o.writeInt(s.n); o.writeUTF(s.window.name)
}
private fun readSpec(i: DataInputStream): AvgSpectrum? =
    if (!i.readBoolean()) null else AvgSpectrum(readFloats(i), i.readDouble(), i.readInt(), i.readInt(), WindowType.valueOf(i.readUTF()))
