package com.fieldaudio.analyzer.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val CHUNK_FRAMES = 2048

/**
 * 单声道浮点播放（AudioTrack 流模式），播放内容已含增益，即增益试听。
 * 每次 play 先停止上一次；播放中 [positionFrame] 跟随，结束或停止后为 null。
 */
class Player {
    private val _position = MutableStateFlow<Long?>(null)
    val positionFrame: StateFlow<Long?> = _position.asStateFlow()

    /** 播放出错时回调（如设备不支持该采样率），在播放线程上调用。 */
    @Volatile var onError: ((String) -> Unit)? = null

    @Volatile private var session = 0
    private var thread: Thread? = null

    fun play(src: ChannelSource, sampleRate: Int, startFrame: Long, endFrame: Long) {
        stop()
        if (endFrame <= startFrame) return
        val mySession = ++session
        _position.value = startFrame
        thread = Thread({ run(mySession, src, sampleRate, startFrame, endFrame) }, "player").apply { start() }
    }

    /**
     * 停止播放。不能用 Thread.interrupt()：播放线程正在 FileChannel 上读取时被中断，
     * 通道会被关闭，整个文件之后都无法再读。只改 session，播放线程在下一块前自行退出。
     */
    fun stop() {
        session++
        thread = null
        _position.value = null
    }

    private fun alive(s: Int) = session == s

    private fun run(s: Int, src: ChannelSource, rate: Int, start: Long, end: Long) {
        val track = try {
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            if (min <= 0) throw IllegalArgumentException("不支持的采样率")
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(min, rate / 5 * 4))
                .build()
        } catch (e: Exception) {
            if (session == s) { _position.value = null; onError?.invoke("无法播放 $rate Hz：${e.message ?: "设备不支持"}") }
            return
        }
        try {
            track.play()
            val buf = FloatArray(CHUNK_FRAMES)
            var pos = start
            while (pos < end && alive(s)) {
                val got = src.read(pos, minOf(CHUNK_FRAMES.toLong(), end - pos).toInt(), buf)
                if (got <= 0) break
                var off = 0
                while (off < got && alive(s)) {
                    val w = track.write(buf, off, got - off, AudioTrack.WRITE_BLOCKING)
                    if (w < 0) throw IllegalStateException("AudioTrack 写入错误 $w")
                    off += w
                }
                pos += got
                if (session == s) _position.value = start + track.playbackHeadPosition
            }
            // 流模式下缓冲没写满起播阈值时不会开始播放（短选区）；stop() 让已写入的数据全部放完
            if (alive(s)) track.stop()
            val total = (pos - start).toInt()
            val deadline = System.nanoTime() + (total * 1_000_000_000L / rate) + 2_000_000_000L
            while (alive(s) && track.playbackHeadPosition < total && System.nanoTime() < deadline) {
                _position.value = start + track.playbackHeadPosition
                Thread.sleep(20)
            }
        } catch (e: Exception) {
            if (session == s) onError?.invoke("播放出错：${e.message}")
        } finally {
            runCatching { if (track.playState != AudioTrack.PLAYSTATE_STOPPED || !alive(s)) { track.pause(); track.flush(); track.stop() } }
            track.release()
            if (session == s) _position.value = null
        }
    }
}
