package com.fieldaudio.analyzer.audio

/** 每个样本在文件里占的字节数。24-in-32 的左/右对齐指有效 24 bit 在 32 bit 容器中的位置。 */
enum class SampleFormat(val bytes: Int) {
    U8(1), S16(2), S24_PACKED(3), S24_IN_32_LEFT(4), S24_IN_32_RIGHT(4), S32(4), F32(4)
}

/**
 * 音频数据的格式与位置。
 * @param dataOffset 第一帧在文件中的字节偏移
 * @param frameCount 完整帧数（末尾不完整的帧已丢弃）
 */
data class AudioInfo(
    val sampleRate: Int,
    val channels: Int,
    val format: SampleFormat,
    val bigEndian: Boolean,
    val dataOffset: Long,
    val frameCount: Long,
) {
    val blockAlign: Int get() = channels * format.bytes
}

class UnsupportedAudioException(msg: String) : Exception(msg)
