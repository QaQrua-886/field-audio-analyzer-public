package com.fieldaudio.analyzer.ui

import android.content.Context

/** 记住显示模块勾选（以及时频图色表，见 ColorMap）。 */
/** 自定义色表最多保存的个数。 */
const val MAX_CUSTOM_MAPS = 20

class DisplayPrefs(context: Context) {
    private val sp = context.getSharedPreferences("display", Context.MODE_PRIVATE)

    fun loadModules(): Modules = Modules(
        wave = sp.getBoolean("mod_wave", true),
        spec = sp.getBoolean("mod_spec", true),
        fft = sp.getBoolean("mod_fft", true),
    ).let { if (it.wave || it.spec || it.fft) it else Modules() }

    fun saveModules(m: Modules) {
        sp.edit().putBoolean("mod_wave", m.wave).putBoolean("mod_spec", m.spec).putBoolean("mod_fft", m.fft).apply()
    }

    /** 当前色表；内置色表按名称取最新定义。默认 Audition。 */
    fun loadColorMap(): ColorMap {
        val m = sp.getString("colormap", null)?.let { decodeColorMap(it) } ?: return ColorMaps.Audition
        return if (sp.getBoolean("colormap_builtin", false)) ColorMaps.presets.firstOrNull { it.name == m.name } ?: m else m
    }

    fun saveColorMap(m: ColorMap) {
        sp.edit().putString("colormap", encode(m)).putBoolean("colormap_builtin", m.builtIn).apply()
    }

    /** 对比灵敏度，默认中。 */
    fun loadSensitivity(): com.fieldaudio.analyzer.compare.Sensitivity =
        com.fieldaudio.analyzer.compare.Sensitivity.entries.firstOrNull { it.name == sp.getString("compare_sens", null) }
            ?: com.fieldaudio.analyzer.compare.Sensitivity.MID

    fun saveSensitivity(s: com.fieldaudio.analyzer.compare.Sensitivity) { sp.edit().putString("compare_sens", s.name).apply() }

    /** 当前项目 ID；null = 无项目。 */
    fun loadProjectId(): String? = sp.getString("project_id", null)

    fun saveProjectId(id: String?) { sp.edit().putString("project_id", id).apply() }

    fun loadCustomMaps(): List<ColorMap> =
        sp.getString("custom_maps", "")!!.split('\n').mapNotNull { decodeColorMap(it) }

    fun saveCustomMaps(list: List<ColorMap>) {
        sp.edit().putString("custom_maps", list.take(MAX_CUSTOM_MAPS).joinToString("\n") { encode(it) }).apply()
    }
}
