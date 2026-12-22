package com.fieldaudio.analyzer.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

/** 解码得到的临时 WAV。sourceLabel 如 "MP3 解码"。 */
data class DecodedFile(val file: File, val mime: String, val sourceLabel: String)

/** 第一个音频轨道的 MIME；不是系统能识别的音频容器时返回 null。 */
fun sniffAudioMime(ctx: Context, uri: Uri): String? = runCatching {
    val ex = MediaExtractor()
    try {
        ex.setDataSource(ctx, uri, null)
        (0 until ex.trackCount).firstNotNullOfOrNull { i ->
            ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.takeIf { it.startsWith("audio/") }
        }
    } finally { ex.release() }
}.getOrNull()

/** 来源说明。有的机型对 FLAC 报告 audio/raw（解析器已解码），这时按扩展名标注。 */
fun sourceLabelFor(mime: String, fileName: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    val fmt = when (mime) {
        "audio/mpeg" -> "MP3"
        "audio/mp4a-latm" -> "AAC"
        "audio/flac" -> "FLAC"
        "audio/vorbis" -> "OGG"
        "audio/opus" -> "Opus"
        "audio/raw" -> when (ext) {
            "flac" -> "FLAC"; "mp3" -> "MP3"; "m4a", "aac", "mp4" -> "AAC"; "ogg" -> "OGG"; "opus" -> "Opus"
            else -> ext.uppercase()
        }
        else -> mime.removePrefix("audio/").uppercase()
    }
    return if (fmt.isEmpty()) "解码" else "$fmt 解码"
}

/**
 * 用系统解码器把 [uri] 解码成 [outDir] 下的 32 bit 浮点 WAV。可取消；取消或出错时删除输出文件。
 * 没有音频轨道或没有可用解码器时抛 [UnsupportedAudioException]。
 */
suspend fun decodeToWav(ctx: Context, uri: Uri, outDir: File, fileName: String, onProgress: (Float) -> Unit): DecodedFile =
    withContext(Dispatchers.IO) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var writer: FloatWavWriter? = null
        outDir.mkdirs()
        val file = File.createTempFile("dec_", ".wav", outDir)
        try {
            try { ex.setDataSource(ctx, uri, null) } catch (e: Exception) { throw UnsupportedAudioException("无法识别的音频文件") }
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw UnsupportedAudioException("文件里没有音频轨道")
            val inFmt = ex.getTrackFormat(track)
            val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
            ex.selectTrack(track)
            val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val c = try { MediaCodec.createDecoderByType(mime) } catch (e: Exception) {
                throw UnsupportedAudioException("不支持的格式：$mime")
            }
            codec = c
            c.configure(inFmt, null, null, 0)
            c.start()

            var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var floats = FloatArray(0)
            while (true) {
                ensureActive()
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    val r2 = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); val c2 = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    // 已经开始写之后格式变了（如 HE-AAC 中途切换）：文件头会与数据不符，宁可报错也不给出错误数据
                    if (writer != null && (r2 != rate || c2 != channels))
                        throw UnsupportedAudioException("解码中途采样率或声道数变化（$rate→$r2 Hz，$channels→$c2 声道），无法可靠解码")
                    rate = r2; channels = c2
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else if (o >= 0) {
                    if (info.size > 0) {
                        val buf = c.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val bytesPer = when (encoding) {
                            AudioFormat.ENCODING_PCM_8BIT -> 1
                            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
                            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
                            else -> 2
                        }
                        val samples = info.size / bytesPer
                        if (floats.size < samples) floats = FloatArray(samples)
                        for (k in 0 until samples) floats[k] = when (encoding) {
                            AudioFormat.ENCODING_PCM_FLOAT -> buf.float
                            AudioFormat.ENCODING_PCM_8BIT -> ((buf.get().toInt() and 0xFF) - 128) / 128f
                            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                                val b0 = buf.get().toInt() and 0xFF; val b1 = buf.get().toInt() and 0xFF; val b2 = buf.get().toInt()
                                ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f
                            }
                            AudioFormat.ENCODING_PCM_32BIT -> buf.int / 2147483648f
                            else -> buf.short / 32768f
                        }
                        val w = writer ?: FloatWavWriter(file, rate, channels).also { writer = it }
                        w.write(floats, samples / channels)
                    }
                    if (durUs > 0) onProgress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            val w = writer ?: throw UnsupportedAudioException("没有解码出音频数据")
            if (w.finish() <= 0) throw UnsupportedAudioException("没有解码出音频数据")
            DecodedFile(file, mime, sourceLabelFor(mime, fileName))
        } catch (e: Throwable) {
            writer?.close()
            file.delete()
            throw e
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }
