package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.audio.FileChannelSource
import com.fieldaudio.analyzer.audio.SampleReader
import com.fieldaudio.analyzer.audio.UnsupportedAudioException
import com.fieldaudio.analyzer.audio.parseWav
import com.fieldaudio.analyzer.dsp.ChannelSource
import com.fieldaudio.analyzer.audio.MonoPart
import com.fieldaudio.analyzer.audio.splitStereo
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** 打开的 WAV：[src] 是第 1 声道。用完 [close] 关文件句柄。 */
class WavInput(
    val file: File, var name: String, val rate: Int, val frames: Long, val channels: Int,
    val src: ChannelSource, private val ch: FileChannel,
) : Closeable {
    override fun close() = ch.close()
    val isOpen: Boolean get() = ch.isOpen
}

fun notWavMessage(f: File) = "不是 WAV 文件：${f.name}。请先用 Audition 转成 WAV"

/** 打开 WAV；不是 WAV、编码不支持或头部截断 → [UnsupportedAudioException]（消息提示用 Audition 转换）。 */
fun openWav(f: File): WavInput {
    val ch = try { FileChannel.open(f.toPath(), StandardOpenOption.READ) } catch (e: IOException) { throw IOException("无法打开 ${f.name}：${e.message}", e) }
    try {
        val bs = FileChannelSource(ch)
        val info = try { parseWav(bs) } catch (e: UnsupportedAudioException) { throw UnsupportedAudioException(notWavMessage(f)) }
        if (info.frameCount <= 0) throw UnsupportedAudioException(notWavMessage(f))
        val reader = SampleReader(bs, info)
        return WavInput(f, f.name, info.sampleRate, info.frameCount, info.channels, { s, n, out -> reader.readChannel(0, s, n, out) }, ch)
    } catch (t: Throwable) { ch.close(); throw t }
}

/** 单声道直接复用原文件。双声道仅在临时目录生成独立 WAV。 */
internal fun prepareWavs(file: File, checkCancel: () -> Unit): List<MonoPart> {
    FileChannel.open(file.toPath(), StandardOpenOption.READ).use { ch ->
        val src = FileChannelSource(ch)
        val info = try { parseWav(src) } catch (_: UnsupportedAudioException) { throw UnsupportedAudioException(notWavMessage(file)) }
        if (info.channels != 2) return listOf(MonoPart(file.name, file))
        return splitStereo(src, info, file.name, File(System.getProperty("java.io.tmpdir")), checkCancel)
            .onEach { it.file.deleteOnExit() }
    }
}
