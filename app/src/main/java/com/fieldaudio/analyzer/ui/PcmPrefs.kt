package com.fieldaudio.analyzer.ui

import android.content.Context
import com.fieldaudio.analyzer.audio.PcmParams
import com.fieldaudio.analyzer.audio.SampleFormat

/** 记住上次使用的裸 PCM 参数。 */
class PcmPrefs(context: Context) {
    private val sp = context.getSharedPreferences("pcm_params", Context.MODE_PRIVATE)

    fun load(): PcmParams {
        val d = PcmParams()
        val fmt = runCatching { SampleFormat.valueOf(sp.getString("format", d.format.name)!!) }.getOrDefault(d.format)
        return PcmParams(
            sampleRate = sp.getInt("rate", d.sampleRate),
            channels = sp.getInt("channels", d.channels),
            format = fmt,
            bigEndian = sp.getBoolean("bigEndian", d.bigEndian),
            headerSkip = sp.getLong("headerSkip", d.headerSkip),
        )
    }

    fun save(p: PcmParams) {
        sp.edit()
            .putInt("rate", p.sampleRate)
            .putInt("channels", p.channels)
            .putString("format", p.format.name)
            .putBoolean("bigEndian", p.bigEndian)
            .putLong("headerSkip", p.headerSkip)
            .apply()
    }
}
