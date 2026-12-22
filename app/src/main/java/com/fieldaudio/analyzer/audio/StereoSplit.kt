package com.fieldaudio.analyzer.audio

import java.io.File
import java.io.IOException

/** name 只用于显示和入库，实际文件使用随机名，避免同名覆盖或使用外部提供的路径。 */
data class MonoPart(val name: String, val file: File)

/** 一次顺序读，直接拆字节，保留 S32 精度和浮点原值。由调用者负责释放成功返回的临时文件。 */
fun splitStereo(src: ByteSource, info: AudioInfo, name: String, cache: File,
                checkCancel: () -> Unit = {}): List<MonoPart> {
    require(info.channels == 2 && info.frameCount > 0)
    val stem = name.substringBeforeLast('.').ifBlank { name }
    val parts = mutableListOf<MonoPart>()
    val format = outputFormatFor(info.format)
    val stride = info.format.bytes
    val bytes = format.bytes
    val skip = if (info.format == SampleFormat.S24_IN_32_LEFT) 1 else 0
    val block = 8192
    val raw = ByteArray(block * info.blockAlign)
    val mono = ByteArray(block * bytes)
    try {
        cache.mkdirs()
        for (side in listOf("L", "R")) {
            parts += MonoPart(stem + "_" + side + ".wav", File.createTempFile("faa-", ".wav", cache))
        }
        parts[0].file.outputStream().use { left ->
            parts[1].file.outputStream().use { right ->
                val outputs = listOf(left, right)
                for (out in outputs) writeMonoHeader(out, info.sampleRate, format, info.frameCount)
                var pos = 0L
                while (pos < info.frameCount) {
                    checkCancel()
                    val n = minOf(info.frameCount - pos, block.toLong()).toInt()
                    val size = n * info.blockAlign
                    if (src.readFully(info.dataOffset + pos * info.blockAlign, raw, 0, size) != size)
                        throw IOException("声道分离失败，音频数据不完整")
                    for (side in 0..1) {
                        var input = side * stride
                        var dst = 0
                        repeat(n) {
                            for (j in skip until skip + bytes)
                                mono[dst++] = raw[input + if (info.bigEndian) stride - 1 - j else j]
                            input += info.blockAlign
                        }
                        outputs[side].write(mono, 0, dst)
                    }
                    pos += n
                }
                if (info.frameCount * bytes % 2L != 0L) for (out in outputs) out.write(0)
            }
        }
        return parts
    } catch (t: Throwable) {
        parts.forEach { it.file.delete() }
        throw t
    }
}
