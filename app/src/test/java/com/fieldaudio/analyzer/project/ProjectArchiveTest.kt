package com.fieldaudio.analyzer.project

import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.synthGolden
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import com.fieldaudio.analyzer.compare.Golden
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.File
import com.fieldaudio.analyzer.library.LibraryStore
import com.fieldaudio.analyzer.library.NewSample
import com.fieldaudio.analyzer.library.OK_TYPE
import com.fieldaudio.analyzer.library.noiseRise
import com.fieldaudio.analyzer.library.synthReport
import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(name: String) = ProjectStore(tmp.newFolder(name))

    private fun export(s: ProjectStore, id: String) = ByteArrayOutputStream().also { exportProject(s, id, it) }.toByteArray()

    private fun read(bytes: ByteArray) = readArchive(ByteArrayInputStream(bytes), tmp.newFolder())

    @Test fun exportImportRoundTrip() {
        val a = store("a"); val p = a.create("产品 A")
        a.setSensitivity(p.id, Sensitivity.HIGH)
        a.addGolden(p.id, synthGolden("g1", 1L, 4.0)); a.addGolden(p.id, synthGolden("g2", 2L, 4.0))
        val b = store("b")
        val q = b.import(read(export(a, p.id)), ImportMode.NEW)
        assertEquals("产品 A", q.name); assertEquals(Sensitivity.HIGH, q.sensitivity)
        assertEquals(listOf("g1", "g2"), q.goldens.map { it.id })
        val ga = a.loadGoldens(p.id); val gb = b.loadGoldens(q.id)
        assertEquals(2, gb.size)
        for (i in ga.indices) assertArrayEquals(ga[i].fp.grid.db, gb[i].fp.grid.db, 0f)
    }

    @Test fun mergeDedupesById() {
        val src = store("src"); val p = src.create("P")
        src.addGolden(p.id, synthGolden("B", 2L, 4.0)); src.addGolden(p.id, synthGolden("C", 3L, 4.0))
        val local = store("local"); val l = local.create("P")
        local.setSensitivity(l.id, Sensitivity.LOW)
        local.addGolden(l.id, synthGolden("A", 1L, 4.0)); local.addGolden(l.id, synthGolden("B", 2L, 4.0))
        val r = local.import(read(export(src, p.id)), ImportMode.MERGE)
        assertEquals(l.id, r.id)
        assertEquals(listOf("A", "B", "C"), r.goldens.map { it.id })
        assertEquals(Sensitivity.LOW, r.sensitivity)
        assertEquals(1, local.list().size)
    }

    @Test fun overwriteReplaces() {
        val src = store("src"); val p = src.create("P")
        src.addGolden(p.id, synthGolden("C", 3L, 4.0))
        val local = store("local"); val l = local.create("P")
        local.addGolden(l.id, synthGolden("A", 1L, 4.0)); local.addGolden(l.id, synthGolden("B", 2L, 4.0))
        val r = local.import(read(export(src, p.id)), ImportMode.OVERWRITE)
        assertEquals(listOf("C"), r.goldens.map { it.id })
        assertEquals(1, local.list().size)
        assertEquals(listOf("C"), local.loadGoldens(r.id).map { it.id })
    }

    @Test(expected = IOException::class) fun zipSlipRejected() {
        val bytes = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("../x.fp")); z.write(1); z.closeEntry() }
        }.toByteArray()
        read(bytes)
    }

    private fun Golden.withDelay(d: Double) = Golden(id, fileName, addedAt, rate, channel, fftN, featureVersion, durationSec, d, env, fp)

    /** 两个同名项目各自登记了不同的第一个金样：时间轴不同，不能合并（Final review Important #1）。 */
    @Test fun mergeRejectsDifferentTimeline() {
        val src = store("src"); val p = src.create("P"); src.addGolden(p.id, synthGolden("X", 1L, 4.0))
        val local = store("local"); val l = local.create("P"); local.addGolden(l.id, synthGolden("A", 1L, 4.0))
        try { local.import(read(export(src, p.id)), ImportMode.MERGE); fail("should reject") }
        catch (e: IOException) { assertTrue(e.message, e.message!!.contains("时间轴")) }
        assertEquals(listOf("A"), local.loadGoldens(l.id).map { it.id })
    }

    @Test fun mergeRejectsSharedGoldenWithDifferentDelay() {
        val src = store("src"); val p = src.create("P"); src.addGolden(p.id, synthGolden("B", 2L, 4.0).withDelay(0.3))
        val local = store("local"); val l = local.create("P")
        local.addGolden(l.id, synthGolden("A", 1L, 4.0)); local.addGolden(l.id, synthGolden("B", 2L, 4.0))
        try { local.import(read(export(src, p.id)), ImportMode.MERGE); fail("should reject") } catch (_: IOException) {}
    }

    /** 包里的金样坏了：覆盖不能先删掉本机项目（Important #3）。 */
    @Test fun overwriteKeepsLocalWhenPackIsBroken() {
        val src = store("src"); val p = src.create("P"); src.addGolden(p.id, synthGolden("C", 3L, 4.0))
        val local = store("local"); val l = local.create("P"); local.addGolden(l.id, synthGolden("A", 1L, 4.0))
        val c = read(export(src, p.id))
        java.io.RandomAccessFile(java.io.File(c.dir, "goldens/C.fp"), "rw").use { it.setLength(it.length() / 2) }
        try { local.import(c, ImportMode.OVERWRITE); fail("should reject") } catch (_: IOException) {}
        assertEquals(listOf(l.id), local.list().map { it.id })
        assertEquals(listOf("A"), local.loadGoldens(l.id).map { it.id })
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    /** project.json 里的金样 ID 会拼进文件路径：必须同样校验（Important #2）。 */
    @Test(expected = IOException::class) fun unsafeGoldenIdInJsonRejected() {
        val json = """{"id":"x","name":"P","sensitivity":"MID","goldens":[{"id":"../../evil","fileName":"a","addedAt":1,"rate":48000,"durationSec":1,"featureVersion":1}]}"""
        read(zipOf("project.json" to json.toByteArray()))
    }

    @Test(expected = IOException::class) fun tooManyEntriesRejected() {
        val json = """{"id":"x","name":"P","sensitivity":"MID","goldens":[]}""".toByteArray()
        read(zipOf("project.json" to json, *Array(MAX_ARCHIVE_ENTRIES + 1) { "goldens/g$it.fp" to byteArrayOf(1) }))
    }

    @Test fun longProjectNameIsCapped() {
        val json = """{"id":"x","name":"${"长".repeat(100)}","sensitivity":"MID","goldens":[]}""".toByteArray()
        assertEquals(PROJECT_NAME_MAX, read(zipOf("project.json" to json)).name.length)
    }

    // ---- 缺陷库随项目导出 / 导入 ----

    private val rep by lazy { synthReport(noiseRise(9)) }
    private fun sample(labels: Set<String>) = NewSample(labels, "", "ng.wav", "base.wav", 48000, 0.12, rep)

    /** 直接写 types.json（测试需要指定类型 ID）。 */
    private fun writeTypes(s: ProjectStore, pid: String, vararg t: Pair<String, String>) {
        val f = File(s.projectDir(pid), "library/types.json"); f.parentFile!!.mkdirs()
        f.writeText(JSONArray().also { a -> for ((id, n) in t) a.put(JSONObject().put("id", id).put("name", n)) }.toString())
    }

    /** 直接改样本标签（模拟包里引用了不存在的类型）。 */
    private fun forceLabels(s: ProjectStore, pid: String, sid: String, vararg labels: String) {
        val f = File(s.projectDir(pid), "library/samples/$sid.json")
        f.writeText(JSONObject(f.readText()).put("labels", JSONArray(labels.toList())).toString())
    }

    @Test fun libraryRoundTrip() {
        val a = store("a"); val p = a.create("P"); val la = LibraryStore(a)
        val t1 = la.createType(p.id, "底噪大"); val t2 = la.createType(p.id, "嗡声")
        la.addSample(p.id, sample(setOf(t1.id)), "s1", 1L); la.addSample(p.id, sample(setOf(t2.id)), "s2", 2L)
        la.addSample(p.id, sample(setOf(OK_TYPE, t1.id)), "s3", 3L)
        val b = store("b"); val q = b.import(read(export(a, p.id)), ImportMode.NEW); val lb = LibraryStore(b)
        assertEquals(la.types(p.id), lb.types(q.id))
        assertEquals(la.samples(p.id).map { it.sample.id to it.sample.labels }, lb.samples(q.id).map { it.sample.id to it.sample.labels })
        for (sid in listOf("s1", "s2", "s3"))
            assertArrayEquals(File(a.projectDir(p.id), "library/samples/$sid.png").readBytes(), File(b.projectDir(q.id), "library/samples/$sid.png").readBytes())
    }

    @Test fun mergeMapsTypesByName() {
        val src = store("src"); val p = src.create("P"); writeTypes(src, p.id, "t9" to "底噪大")
        LibraryStore(src).addSample(p.id, sample(setOf("t9")), "S", 1L)
        val local = store("local"); val l = local.create("P"); writeTypes(local, l.id, "t1" to "底噪大")
        local.import(read(export(src, p.id)), ImportMode.MERGE)
        val lib = LibraryStore(local)
        assertEquals(listOf(OK_TYPE, "t1"), lib.types(l.id).map { it.id })
        assertEquals(setOf("t1"), lib.samples(l.id).single().sample.labels)
    }

    @Test fun danglingTypeDropped() {
        val src = store("src"); val p = src.create("P"); writeTypes(src, p.id, "t1" to "A")
        val ls = LibraryStore(src)
        ls.addSample(p.id, sample(setOf("t1")), "S1", 1L); ls.addSample(p.id, sample(setOf("t1")), "S2", 2L)
        forceLabels(src, p.id, "S1", "t1", "tX"); forceLabels(src, p.id, "S2", "tX")
        for (mode in listOf(ImportMode.MERGE, ImportMode.NEW)) {
            val local = store("local$mode"); val l = local.create("P")
            val q = local.import(read(export(src, p.id)), mode)
            val got = LibraryStore(local).samples(q.id)
            assertEquals("$mode", listOf("S1" to setOf("t1")), got.map { it.sample.id to it.sample.labels })
            if (mode == ImportMode.MERGE) assertEquals(l.id, q.id)
        }
    }

    @Test fun sampleIdDeduped() {
        val src = store("src"); val p = src.create("P"); LibraryStore(src).addSample(p.id, sample(setOf(OK_TYPE)), "S", 1L)
        val local = store("local"); val l = local.create("P"); val ll = LibraryStore(local)
        val t = ll.createType(l.id, "A"); ll.addSample(l.id, sample(setOf(t.id)), "S", 5L)
        local.import(read(export(src, p.id)), ImportMode.MERGE)
        assertEquals(listOf("S" to setOf(t.id)), ll.samples(l.id).map { it.sample.id to it.sample.labels })
    }
}
