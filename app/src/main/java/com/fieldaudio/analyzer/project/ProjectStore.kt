package com.fieldaudio.analyzer.project

import com.fieldaudio.analyzer.library.DiagnosticBands

import com.fieldaudio.analyzer.compare.FEATURE_VERSION
import com.fieldaudio.analyzer.compare.FP_GRID_N
import com.fieldaudio.analyzer.compare.Golden
import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.readGolden
import com.fieldaudio.analyzer.compare.writeGolden
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** 项目里一个金样的元数据。[ok] = false 表示文件损坏 / 缺失或特征版本旧，需要重新登记。 */
data class GoldenMeta(val id: String, val fileName: String, val addedAt: Long, val rate: Int, val durationSec: Double, val featureVersion: Int, val ok: Boolean)

/** 项目 / 金样 ID 的允许字符（ID 会拼进文件路径，不能含 / 或 ..）。 */
val SAFE_ID = Regex("""[A-Za-z0-9_\-]{1,64}""")

/** 项目名最长字数（界面输入框和导入时都按这个截断）。 */
const val PROJECT_NAME_MAX = 40

data class Project(val id: String, val name: String, val sensitivity: Sensitivity, val goldens: List<GoldenMeta>,
                   val bands: DiagnosticBands = DiagnosticBands())

internal fun JSONObject.readBands(): DiagnosticBands = runCatching {
    val b = getJSONArray("diagnosticHz")
    DiagnosticBands(b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3))
}.getOrDefault(DiagnosticBands())

/**
 * 项目存储：`root/<projectId>/project.json` + `root/<projectId>/goldens/<goldenId>.fp`。
 * 所有写入先写临时文件再改名，写一半崩溃不留坏文件。金样文件长度记在 project.json 里，截断的文件不用整读就能认出。
 */
class ProjectStore(private val root: File) {
    private fun dir(id: String): File { require(SAFE_ID.matches(id)) { "非法项目 ID" }; return File(root, id) }
    private fun json(id: String) = File(dir(id), "project.json")
    private fun goldenFile(id: String, goldenId: String): File {
        require(SAFE_ID.matches(goldenId)) { "非法金样 ID" }
        return File(File(dir(id), "goldens"), "$goldenId.fp")
    }

    @Synchronized fun list(): List<Project> =
        (root.listFiles() ?: emptyArray()).filter { it.isDirectory && SAFE_ID.matches(it.name) }.mapNotNull { d -> runCatching { read(d.name) }.getOrNull() }
            .sortedBy { it.name }

    @Synchronized fun create(name: String): Project {
        val id = UUID.randomUUID().toString()
        File(dir(id), "goldens").mkdirs()
        save(id, JSONObject().put("id", id).put("name", name).put("sensitivity", Sensitivity.MID.name).put("goldens", JSONArray()))
        return read(id)
    }

    @Synchronized fun rename(id: String, name: String) = update(id) { it.put("name", name) }

    @Synchronized fun setBands(id: String, bands: DiagnosticBands) = update(id) {
        it.put("diagnosticHz", JSONArray(bands.edges))
    }

    @Synchronized fun setSensitivity(id: String, s: Sensitivity) = update(id) { it.put("sensitivity", s.name) }

    @Synchronized fun delete(id: String) { dir(id).deleteRecursively() }

    /** 加一个金样（同 ID 的替换）。先写好 .fp 再改 project.json。项目已被删除时抛 [IOException]，不留孤儿目录。 */
    @Synchronized fun addGolden(id: String, g: Golden) {
        if (!json(id).isFile) throw IOException("项目已被删除")
        val f = goldenFile(id, g.id)
        f.parentFile!!.mkdirs()
        atomicWrite(f) { writeGolden(g, it) }
        val meta = JSONObject().put("id", g.id).put("fileName", g.fileName).put("addedAt", g.addedAt).put("rate", g.rate)
            .put("durationSec", g.durationSec).put("featureVersion", g.featureVersion).put("fftN", g.fftN).put("bytes", f.length())
        update(id) { o ->
            val arr = JSONArray()
            val old = o.getJSONArray("goldens")
            for (k in 0 until old.length()) if (old.optJSONObject(k)?.optString("id") != g.id) arr.put(old.get(k))
            o.put("goldens", arr.put(meta))
        }
    }

    @Synchronized fun removeGolden(id: String, goldenId: String) {
        update(id) { o ->
            val arr = JSONArray(); val old = o.getJSONArray("goldens")
            // 坏记录（id 缺失时界面显示为 "?"）也能删掉
            for (k in 0 until old.length()) {
                val gid = old.optJSONObject(k)?.optString("id").orEmpty().ifEmpty { "?" }
                if (gid != goldenId) arr.put(old.get(k))
            }
            o.put("goldens", arr)
        }
        if (SAFE_ID.matches(goldenId)) goldenFile(id, goldenId).delete()
    }

    /**
     * 可用的金样（损坏 / 版本旧 / FFT 设置不同的跳过），按登记时间升序，第一个为锚点。
     * 只在读元数据时持锁：读几个 5 MB 的文件期间不挡住主线程上的 list() 等操作（同时被删的文件读失败即跳过）。
     */
    fun loadGoldens(id: String): List<Golden> {
        val metas = synchronized(this) { read(id).goldens.filter { it.ok } }
        return metas.mapNotNull { m ->
            try { goldenFile(id, m.id).inputStream().use { readGolden(it) }.takeIf { it.featureVersion == FEATURE_VERSION && it.fftN == FP_GRID_N } }
            catch (_: IOException) { null }
        }
    }

    /** 项目目录（导出 / 导入用）。 */
    internal fun projectDir(id: String) = dir(id)

    private fun read(id: String): Project {
        val o = JSONObject(json(id).readText())
        val arr = o.getJSONArray("goldens")
        // 一条记录坏了只把这一条标成不可用（需要重新登记），不让整个项目从列表里消失
        val gs = (0 until arr.length()).map { k ->
            val g = arr.optJSONObject(k)
            try {
                val gid = g!!.getString("id"); val f = if (SAFE_ID.matches(gid)) goldenFile(id, gid) else null
                val ver = g.getInt("featureVersion")
                GoldenMeta(gid, g.getString("fileName"), g.getLong("addedAt"), g.getInt("rate"), g.getDouble("durationSec"), ver,
                    ver == FEATURE_VERSION && g.optInt("fftN", FP_GRID_N) == FP_GRID_N && f != null && f.isFile && f.length() == g.optLong("bytes", -1L))
            } catch (_: RuntimeException) {
                val gid = g?.optString("id").orEmpty().ifEmpty { "?" }
                GoldenMeta(gid, g?.optString("fileName").orEmpty().ifEmpty { gid }, g?.optLong("addedAt", Long.MAX_VALUE) ?: Long.MAX_VALUE,
                    g?.optInt("rate") ?: 0, g?.optDouble("durationSec", 0.0) ?: 0.0, g?.optInt("featureVersion") ?: 0, false)
            }
        }.sortedBy { it.addedAt }
        val sens = runCatching { Sensitivity.valueOf(o.getString("sensitivity")) }.getOrDefault(Sensitivity.MID)
        return Project(o.getString("id"), o.getString("name"), sens, gs, o.readBands())
    }

    private fun update(id: String, f: (JSONObject) -> Unit) {
        val o = JSONObject(json(id).readText()); f(o); save(id, o)
    }

    private fun save(id: String, o: JSONObject) = atomicWrite(json(id)) { it.write(o.toString(2).toByteArray(Charsets.UTF_8)) }
}

/** 先写临时文件、同步到磁盘再改名：写一半崩溃不留坏文件。 */
internal fun atomicWrite(target: File, body: (OutputStream) -> Unit) {
    val tmp = File(target.parentFile, target.name + ".tmp")
    try {
        tmp.outputStream().use { body(it); it.fd.sync() }
        try { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
        catch (_: AtomicMoveNotSupportedException) { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
    } finally { tmp.delete() }
}
