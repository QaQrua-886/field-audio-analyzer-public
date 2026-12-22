package com.fieldaudio.analyzer.edit

import com.fieldaudio.analyzer.audio.SampleReader
import com.fieldaudio.analyzer.dsp.ChannelSource
import kotlin.math.abs

/** 某一声道读出后按顺序乘上所有覆盖该帧的增益。原文件不改动。 */
class EditedChannel(val reader: SampleReader, val channel: Int, val history: EditHistory) : ChannelSource {

    val frameCount: Long get() = reader.info.frameCount
    val sampleRate: Int get() = reader.info.sampleRate

    override fun read(startFrame: Long, count: Int, out: FloatArray): Int {
        val got = reader.readChannel(channel, startFrame, count, out)
        if (got <= 0) return got
        val end = startFrame + got
        for (e in history.edits) { // 快照，后台读取期间主线程改动不会造成半新半旧
            val from = maxOf(e.startFrame, startFrame)
            val to = minOf(e.endFrame, end)
            if (from >= to) continue
            val g = e.factor
            for (i in (from - startFrame).toInt() until (to - startFrame).toInt()) out[i] *= g
        }
        return got
    }
}

/** [start, end) 内 |x| > 1.0（应用增益后会削波）的样本数。 */
fun EditedChannel.countClips(start: Long, end: Long, checkCancel: () -> Unit = {}): Long {
    val buf = FloatArray(65536)
    var pos = maxOf(0L, start)
    val stop = minOf(end, frameCount)
    var clips = 0L
    while (pos < stop) {
        checkCancel()
        val got = read(pos, minOf(buf.size.toLong(), stop - pos).toInt(), buf)
        if (got <= 0) break
        for (i in 0 until got) if (abs(buf[i]) > 1f) clips++
        pos += got
    }
    return clips
}
