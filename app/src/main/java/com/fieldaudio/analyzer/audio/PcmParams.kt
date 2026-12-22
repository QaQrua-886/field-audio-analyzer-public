package com.fieldaudio.analyzer.audio

/** 裸 PCM 文件的参数（用户在打开时填写）。 */
data class PcmParams(
    val sampleRate: Int = 48000,
    val channels: Int = 1,
    val format: SampleFormat = SampleFormat.S16,
    val bigEndian: Boolean = false,
    val headerSkip: Long = 0,
) {
    /** 跳过 [headerSkip] 字节后按整帧计算帧数，末尾不完整的帧丢弃。 */
    fun toAudioInfo(fileSize: Long): AudioInfo {
        require(sampleRate > 0) { "采样率必须大于 0" }
        require(channels in 1..MAX_CHANNELS) { "声道数必须在 1–$MAX_CHANNELS 之间" }
        require(headerSkip >= 0) { "跳过字节数不能为负" }
        val blockAlign = channels * format.bytes
        val frames = maxOf(0L, fileSize - headerSkip) / blockAlign
        return AudioInfo(sampleRate, channels, format, bigEndian, headerSkip, frames)
    }
}
