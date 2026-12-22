package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.compare.CompareReport
import com.fieldaudio.analyzer.project.ProjectStore
import com.fieldaudio.analyzer.project.SAFE_ID
import com.fieldaudio.analyzer.project.atomicWrite
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** 缺陷类型。[OK_TYPE] 固定存在，不能改名 / 删除 / 合并掉。 */
data class DefectType(val id: String, val name: String)

/** 库里的一条样本。[stale] = 特征版本与当前不同（"需要重算"），保留但不参与匹配。 */
class SampleRecord(
    val sample: LibSample, val note: String, val ngName: String, val baseName: String, val rate: Int,
    val delaySec: Double?, val createdAt: Long, val stale: Boolean,
)

/** 要加入库的样本（人工分类结果 + 这次对比的报告）。 */
class NewSample(
    val labels: Set<String>, val note: String, val ngName: String, val baseName: String, val rate: Int,
    val delaySec: Double?, val report: CompareReport,
)

const val OK_TYPE_NAME = "OK（无缺陷）"

/**
 * 缺陷库（所有方法都在 [ProjectStore] 的锁里执行：与删项目 / 导入互斥，多个实例之间也互斥）：`<项目目录>/library/types.json` + `library/samples/<id>.json|png`。
 * 所有写入先写临时文件再改名。PNG 是 16 位灰度差异图（刻度记在 JSON 里），留给以后的图像识别用。
 */
class LibraryStore(private val projects: ProjectStore) {
    private fun libDir(pid: String) = File(projects.projectDir(pid), "library")
    private fun typesFile(pid: String) = File(libDir(pid), "types.json")
    private fun samplesDir(pid: String) = File(libDir(pid), "samples")
    private fun sampleJson(pid: String, sid: String): File { require(SAFE_ID.matches(sid)) { "非法样本 ID" }; return File(samplesDir(pid), "$sid.json") }
    private fun samplePng(pid: String, sid: String): File { require(SAFE_ID.matches(sid)) { "非法样本 ID" }; return File(samplesDir(pid), "$sid.png") }

    private fun requireProject(pid: String) { if (!File(projects.projectDir(pid), "project.json").isFile) throw IOException("项目已被删除") }

    /** 用户自建的类型（不含 OK）。文件缺失 / 损坏视为空。 */
    private fun userTypes(pid: String): List<DefectType> {
        val f = typesFile(pid)
        if (!f.isFile) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { k ->
                val o = arr.optJSONObject(k) ?: return@mapNotNull null
                val id = o.optString("id"); val name = o.optString("name")
                if (SAFE_ID.matches(id) && id != OK_TYPE && name.isNotBlank()) DefectType(id, name) else null
            }
        } catch (_: RuntimeException) { emptyList() }
    }

    private fun saveTypes(pid: String, ts: List<DefectType>) {
        requireProject(pid)
        libDir(pid).mkdirs()
        val arr = JSONArray()
        for (t in ts) arr.put(JSONObject().put("id", t.id).put("name", t.name))
        atomicWrite(typesFile(pid)) { it.write(arr.toString(2).toByteArray(Charsets.UTF_8)) }
    }

    fun types(pid: String): List<DefectType> = synchronized(projects) { listOf(DefectType(OK_TYPE, OK_TYPE_NAME)) + userTypes(pid) }

    fun createType(pid: String, name: String): DefectType = synchronized(projects) {
        val n = name.trim(); require(n.isNotEmpty()) { "类型名不能为空" }
        types(pid).firstOrNull { it.name == n }?.let { return it }
        val t = DefectType(UUID.randomUUID().toString(), n)
        saveTypes(pid, userTypes(pid) + t)
        return t
    }

    fun renameType(pid: String, typeId: String, name: String): Unit = synchronized(projects) {
        require(typeId != OK_TYPE) { "OK 类型不能改名" }
        val n = name.trim(); require(n.isNotEmpty()) { "类型名不能为空" }
        val ts = userTypes(pid)
        require(ts.any { it.id == typeId }) { "类型不存在" }
        saveTypes(pid, ts.map { if (it.id == typeId) it.copy(name = n) else it })
    }

    /** 把 [from] 的样本都改标为 [into]，再删掉 [from]。 */
    fun mergeTypes(pid: String, from: String, into: String): Unit = synchronized(projects) {
        require(from != OK_TYPE) { "OK 类型不能被合并掉" }
        require(from != into) { "不能合并到自己" }
        val all = types(pid)
        require(all.any { it.id == from } && all.any { it.id == into }) { "类型不存在" }
        for (r in samples(pid)) if (from in r.sample.labels) rewriteLabels(pid, r.sample.id, r.sample.labels - from + into)
        saveTypes(pid, userTypes(pid).filter { it.id != from })
    }

    fun deleteType(pid: String, typeId: String): Unit = synchronized(projects) {
        require(typeId != OK_TYPE) { "OK 类型不能删除" }
        if (samples(pid).any { typeId in it.sample.labels }) throw IllegalStateException("还有样本使用此类型")
        saveTypes(pid, userTypes(pid).filter { it.id != typeId })
    }

    fun addSample(pid: String, s: NewSample, id: String, now: Long): SampleRecord = synchronized(projects) {
        require(s.labels.isNotEmpty()) { "至少选一个类型" }
        val known = types(pid).map { it.id }.toSet()
        require(known.containsAll(s.labels)) { "类型不存在" }
        requireProject(pid)
        val jf = sampleJson(pid, id); val pf = samplePng(pid, id)
        jf.parentFile!!.mkdirs()
        val rep = s.report
        val features = defectFeatures(rep)
        val summary = rep.findings.take(10).joinToString("\n") { it.text }
        val o = JSONObject().put("id", id).put("labels", JSONArray(s.labels.sorted())).put("note", s.note)
            .put("ngName", s.ngName).put("baseName", s.baseName).put("rate", s.rate).put("createdAt", now)
            .put("featureVersion", LIB_FEATURE_VERSION).put("summary", summary)
            .put("features", JSONArray().also { a -> for (v in features) a.put(if (v.isNaN()) JSONObject.NULL else v.toDouble()) })
        if (s.delaySec != null) o.put("delaySec", s.delaySec)
        val img = rep.diffImage
        if (img != null) {
            atomicWrite(pf) { writeGray16Png(img.cols, img.rows, diffImagePixels(img), it) }
            o.put("diffImage", JSONObject().put("loHz", img.loHz).put("hiHz", img.hiHz).put("startSec", img.startSec).put("endSec", img.endSec)
                .put("rows", img.rows).put("cols", img.cols).put("dbMin", DIFF_PNG_DB_MIN.toDouble()).put("dbMax", DIFF_PNG_DB_MAX.toDouble()))
        } else pf.delete()
        atomicWrite(jf) { it.write(o.toString(2).toByteArray(Charsets.UTF_8)) }
        return parse(o)
    }

    /** 所有样本，按加入时间升序；坏 JSON 跳过。 */
    fun samples(pid: String): List<SampleRecord> = synchronized(projects) {
        (samplesDir(pid).listFiles() ?: emptyArray())
            .filter { it.isFile && it.name.endsWith(".json") && SAFE_ID.matches(it.name.removeSuffix(".json")) }
            .mapNotNull { f -> try { parse(JSONObject(f.readText())).takeIf { it.sample.id == f.name.removeSuffix(".json") } } catch (_: Exception) { null } }
            .sortedWith(compareBy({ it.createdAt }, { it.sample.id }))
    }

    fun relabel(pid: String, sampleId: String, labels: Set<String>): Unit = synchronized(projects) {
        require(labels.isNotEmpty()) { "至少选一个类型" }
        require(types(pid).map { it.id }.toSet().containsAll(labels)) { "类型不存在" }
        rewriteLabels(pid, sampleId, labels)
    }

    fun deleteSample(pid: String, sampleId: String): Unit = synchronized(projects) {
        sampleJson(pid, sampleId).delete(); samplePng(pid, sampleId).delete()
    }

    /** 可参与匹配的样本（特征版本是当前的）。 */
    private val imageCache = object : LinkedHashMap<String, ImagePattern>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImagePattern>?) = size > 512
    }

    fun matchable(pid: String): List<LibSample> = synchronized(projects) {
        samples(pid).filter { !it.stale }.map { record ->
            val s = record.sample
            val png = samplePng(pid, s.id)
            val img = if (!png.isFile) null else try {
                val key = png.absolutePath + ":" + png.length() + ":" + png.lastModified() + ":" + record.createdAt
                imageCache.getOrPut(key) {
                    readPattern(png, JSONObject(sampleJson(pid, s.id).readText()).getJSONObject("diffImage"))
                }
            } catch (_: Exception) { null }
            LibSample(s.id, s.labels, s.features, s.featureVersion, s.summary, img, record.ngName)
        }
    }

    /**
     * 把另一个项目包里的缺陷库并入（导入项目用）。类型按名称合并：本机已有同名类型 → 用本机 ID；
     * 否则新建，保留包里 ID（与本机 ID 冲突时换新 ID）。样本按 ID 去重（本机已有的保留本机），
     * 标签按映射改写，包里没有定义的类型 ID 丢掉，丢光标签的样本不导入。坏文件跳过。
     */
    internal fun mergeFrom(pid: String, packLib: File): Unit = synchronized(projects) {
        requireProject(pid)
        val packTypes = try {
            val arr = JSONArray(File(packLib, "types.json").takeIf { it.isFile }?.readText() ?: "[]")
            (0 until arr.length()).mapNotNull { k ->
                val o = arr.optJSONObject(k) ?: return@mapNotNull null
                val id = o.optString("id"); val name = o.optString("name").trim()
                if (SAFE_ID.matches(id) && id != OK_TYPE && name.isNotEmpty()) DefectType(id, name) else null
            }
        } catch (_: RuntimeException) { emptyList() }
        val local = userTypes(pid).toMutableList()
        val map = mutableMapOf(OK_TYPE to OK_TYPE)
        for (t in packTypes) {
            if (t.id in map) continue
            val same = if (t.name == OK_TYPE_NAME) DefectType(OK_TYPE, OK_TYPE_NAME) else local.firstOrNull { it.name == t.name }
            if (same != null) { map[t.id] = same.id; continue }
            val id = if (local.any { it.id == t.id }) UUID.randomUUID().toString() else t.id
            local += DefectType(id, t.name); map[t.id] = id
        }
        saveTypes(pid, local)
        val files = (File(packLib, "samples").listFiles() ?: emptyArray())
            .filter { it.isFile && it.name.endsWith(".json") && SAFE_ID.matches(it.name.removeSuffix(".json")) }
        for (f in files) {
            val sid = f.name.removeSuffix(".json")
            val jf = sampleJson(pid, sid)
            if (jf.exists()) continue
            val o = try { JSONObject(f.readText()).also { parse(it) } } catch (_: Exception) { continue }
            if (o.getString("id") != sid) continue
            val la = o.getJSONArray("labels")
            val labels = (0 until la.length()).mapNotNull { map[la.optString(it)] }.toSortedSet()
            if (labels.isEmpty()) continue
            o.put("labels", JSONArray(labels.toList()))
            jf.parentFile!!.mkdirs()
            val png = File(f.parentFile, "$sid.png")
            if (png.isFile) atomicWrite(samplePng(pid, sid)) { out -> png.inputStream().use { it.copyTo(out) } }
            atomicWrite(jf) { it.write(o.toString(2).toByteArray(Charsets.UTF_8)) }
        }
    }

    private fun rewriteLabels(pid: String, sid: String, labels: Set<String>) {
        requireProject(pid)
        val f = sampleJson(pid, sid)
        if (!f.isFile) throw IOException("样本不存在")
        val o = JSONObject(f.readText()).put("labels", JSONArray(labels.sorted()))
        atomicWrite(f) { it.write(o.toString(2).toByteArray(Charsets.UTF_8)) }
    }

    private fun parse(o: JSONObject): SampleRecord {
        val id = o.getString("id"); require(SAFE_ID.matches(id))
        val la = o.getJSONArray("labels")
        val labels = (0 until la.length()).map { la.getString(it) }.toSet()
        val fa = o.getJSONArray("features")
        val features = FloatArray(fa.length()) { k -> if (fa.isNull(k)) Float.NaN else fa.getDouble(k).toFloat() }
        val ver = o.getInt("featureVersion")
        return SampleRecord(
            LibSample(id, labels, features, ver, o.optString("summary")), o.optString("note"), o.optString("ngName"), o.optString("baseName"),
            o.optInt("rate"), if (o.has("delaySec") && !o.isNull("delaySec")) o.getDouble("delaySec") else null, o.getLong("createdAt"),
            ver != LIB_FEATURE_VERSION || features.size != FEATURE_NAMES.size,
        )
    }
}
