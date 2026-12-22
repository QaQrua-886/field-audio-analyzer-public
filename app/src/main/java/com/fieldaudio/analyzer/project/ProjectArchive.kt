package com.fieldaudio.analyzer.project

import com.fieldaudio.analyzer.library.DiagnosticBands

import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.readGolden
import com.fieldaudio.analyzer.library.LibraryStore
import org.json.JSONObject
import kotlin.math.abs
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val BAD = "文件不是有效的项目包"
/** 单个条目上限（防止恶意压缩包撑爆存储）：金样文件 ≤ 8 MB，留余量。 */
private const val MAX_ENTRY = 64L shl 20
/** 项目包里除 project.json 外最多的条目数（金样 + 缺陷库文件）。 */
const val MAX_ARCHIVE_ENTRIES = 2000
/** 解开后的总字节上限。 */
private const val MAX_TOTAL = 1L shl 30
/** 两份同一金样的延时相差超过此值（秒）视为不在同一时间轴。 */
private const val SAME_AXIS_SEC = 0.002

/** 解开的项目包：项目名、灵敏度、金样元数据；金样文件在 [dir]/goldens/ 下。 */
class ArchiveContent(val name: String, val sensitivity: Sensitivity, val goldenIds: List<String>, val dir: File, val bands: DiagnosticBands = DiagnosticBands())

private val LIBRARY_SAMPLE = Regex("""[A-Za-z0-9_\-]{1,64}\.(json|png)""")

enum class ImportMode { NEW, MERGE, OVERWRITE }

/** 导出：zip 内为 project.json + goldens/<id>.fp + library/types.json + library/samples/<id>.json|png。 */
fun exportProject(store: ProjectStore, id: String, out: OutputStream) {
    val d = store.projectDir(id)
    val zip = ZipOutputStream(out)
    zip.putNextEntry(ZipEntry("project.json")); File(d, "project.json").inputStream().use { it.copyTo(zip) }; zip.closeEntry()
    (File(d, "goldens").listFiles() ?: emptyArray()).filter { it.isFile && it.name.endsWith(".fp") }.sortedBy { it.name }.forEach { f ->
        zip.putNextEntry(ZipEntry("goldens/${f.name}")); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
    }
    val lib = File(d, "library")
    File(lib, "types.json").takeIf { it.isFile }?.let { f -> zip.putNextEntry(ZipEntry("library/types.json")); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
    (File(lib, "samples").listFiles() ?: emptyArray()).filter { it.isFile && LIBRARY_SAMPLE.matches(it.name) }.sortedBy { it.name }.forEach { f ->
        zip.putNextEntry(ZipEntry("library/samples/${f.name}")); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
    }
    zip.finish(); zip.flush()
}

/** 解到 [tmp]（应为空目录）。条目名含 ".."、绝对路径或不在允许位置时抛 [IOException]。 */
fun readArchive(input: InputStream, tmp: File): ArchiveContent {
    val ok = Regex("""project\.json|goldens/[A-Za-z0-9_\-]{1,64}\.fp|library/types\.json|library/samples/[A-Za-z0-9_\-]{1,64}\.(json|png)""")
    try {
        var count = 0; var all = 0L
        ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                if (!ok.matches(e.name)) throw IOException(BAD)
                if (e.name != "project.json" && ++count > MAX_ARCHIVE_ENTRIES) throw IOException(BAD)
                val f = File(tmp, e.name)
                if (!f.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) throw IOException(BAD)
                f.parentFile!!.mkdirs()
                f.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16); var total = 0L
                    while (true) {
                        val n = z.read(buf); if (n < 0) break
                        total += n; all += n
                        if (total > MAX_ENTRY || all > MAX_TOTAL) throw IOException(BAD)
                        o.write(buf, 0, n)
                    }
                }
            }
        }
        val o = JSONObject(File(tmp, "project.json").takeIf { it.isFile }?.readText() ?: throw IOException(BAD))
        val arr = o.getJSONArray("goldens")
        val ids = (0 until arr.length()).map { arr.getJSONObject(it).getString("id") }
        if (ids.any { !SAFE_ID.matches(it) }) throw IOException(BAD)
        val sens = runCatching { Sensitivity.valueOf(o.getString("sensitivity")) }.getOrDefault(Sensitivity.MID)
        val name = o.getString("name").trim().take(PROJECT_NAME_MAX).ifEmpty { throw IOException(BAD) }
        return ArchiveContent(name, sens, ids, tmp, o.readBands())
    } catch (e: IOException) { throw if (e.message == BAD) e else IOException(BAD, e) }
    catch (e: RuntimeException) { throw IOException(BAD, e) }
}

/** 包里能读出来的金样：ID → 相对锚点的延时（逐个读，不同时占内存）。 */
private fun packDelays(content: ArchiveContent): Map<String, Double> = content.goldenIds.mapNotNull { gid ->
    try { File(File(content.dir, "goldens"), "$gid.fp").inputStream().use { readGolden(it) }.takeIf { it.id == gid }?.let { gid to it.delayToAnchorSec } }
    catch (_: IOException) { null }
}.toMap()

private fun ProjectStore.addFromPack(content: ArchiveContent, projectId: String, ids: Collection<String>) {
    for (gid in ids) {
        val g = try { File(File(content.dir, "goldens"), "$gid.fp").inputStream().use { readGolden(it) } } catch (_: IOException) { continue }
        if (g.id == gid) addGolden(projectId, g)
    }
}

/**
 * 导入。
 * - NEW：新建项目（同名也新建），包里坏的金样跳过。
 * - MERGE：并入第一个同名项目，按金样 ID 去重，项目设置以本机为准。所有指纹都在各自项目第一个金样的时间轴上，
 *   所以两边必须至少共有一个金样且它在两边的延时相同（同一时间轴），否则拒绝（本机有金样、包里也有时）。
 * - OVERWRITE：先把包完整导入成新项目，成功后才删除本机同名项目；包里有坏金样时不覆盖。
 * 返回导入后的项目。
 */
fun ProjectStore.import(content: ArchiveContent, mode: ImportMode): Project {
    val same = list().filter { it.name == content.name }
    val pack = packDelays(content)
    if (mode == ImportMode.MERGE && same.isNotEmpty()) {
        val target = same.first()
        val local = loadGoldens(target.id).associate { it.id to it.delayToAnchorSec }
        if (local.isNotEmpty() && pack.isNotEmpty()) {
            val shared = pack.keys.filter { it in local }
            if (shared.isEmpty() || shared.any { abs(pack[it]!! - local[it]!!) > SAME_AXIS_SEC })
                throw IOException("两个项目的第一个金样不同，金样不在同一时间轴上，不能合并；可以选覆盖或另存为新项目")
        }
        val have = target.goldens.map { it.id }.toSet()
        addFromPack(content, target.id, pack.keys.filter { it !in have })
        LibraryStore(this).mergeFrom(target.id, File(content.dir, "library"))
        return list().first { it.id == target.id }
    }
    if (mode == ImportMode.OVERWRITE && pack.size < content.goldenIds.size)
        throw IOException("项目包里有 ${content.goldenIds.size - pack.size} 个金样已损坏，未覆盖本机项目")
    val p = create(content.name)
    try {
        setSensitivity(p.id, content.sensitivity)
        setBands(p.id, content.bands)
        addFromPack(content, p.id, content.goldenIds)
        LibraryStore(this).mergeFrom(p.id, File(content.dir, "library"))
    } catch (t: Throwable) { delete(p.id); throw t }
    if (mode == ImportMode.OVERWRITE) same.forEach { delete(it.id) }
    return list().first { it.id == p.id }
}
