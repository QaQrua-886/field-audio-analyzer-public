package com.fieldaudio.analyzer.project

import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.compare.synthGolden
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class ProjectStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun createRenameDeleteList() {
        val s = ProjectStore(tmp.root)
        val a = s.create("产品 A"); val b = s.create("产品 B")
        assertEquals(setOf("产品 A", "产品 B"), s.list().map { it.name }.toSet())
        s.rename(a.id, "产品 A2")
        s.setSensitivity(a.id, Sensitivity.HIGH)
        val again = ProjectStore(tmp.root).list().first { it.id == a.id }
        assertEquals("产品 A2", again.name); assertEquals(Sensitivity.HIGH, again.sensitivity)
        assertEquals(Sensitivity.MID, s.list().first { it.id == b.id }.sensitivity)
        s.delete(b.id)
        assertEquals(listOf(a.id), s.list().map { it.id })
        assertFalse(File(tmp.root, b.id).exists())
    }

    @Test fun goldensPersistAndOrder() {
        val s = ProjectStore(tmp.root)
        val p = s.create("p")
        s.addGolden(p.id, synthGolden("g3", 30L, 4.0))
        s.addGolden(p.id, synthGolden("g1", 10L, 4.0))
        s.addGolden(p.id, synthGolden("g2", 20L, 4.0))
        val s2 = ProjectStore(tmp.root)
        assertEquals(listOf("g1", "g2", "g3"), s2.list().single().goldens.map { it.id })
        assertTrue(s2.list().single().goldens.all { it.ok })
        assertEquals(listOf("g1", "g2", "g3"), s2.loadGoldens(p.id).map { it.id })
        s2.removeGolden(p.id, "g2")
        assertEquals(listOf("g1", "g3"), ProjectStore(tmp.root).loadGoldens(p.id).map { it.id })
    }

    @Test fun corruptFileIsSkippedNotFatal() {
        val s = ProjectStore(tmp.root)
        val p = s.create("p")
        for ((i, id) in listOf("a", "b", "c").withIndex()) s.addGolden(p.id, synthGolden(id, i.toLong(), 4.0))
        val f = File(tmp.root, "${p.id}/goldens/b.fp")
        RandomAccessFile(f, "rw").use { it.setLength(it.length() / 2) }
        val metas = ProjectStore(tmp.root).list().single().goldens
        assertEquals(listOf(true, false, true), metas.map { it.ok })
        assertEquals(listOf("a", "c"), ProjectStore(tmp.root).loadGoldens(p.id).map { it.id })
    }

    @Test fun oldVersionFlagged() {
        val s = ProjectStore(tmp.root)
        val p = s.create("p")
        s.addGolden(p.id, synthGolden("new", 1L, 4.0))
        s.addGolden(p.id, synthGolden("old", 2L, 4.0, featureVersion = 0))
        val metas = s.list().single().goldens
        assertEquals(listOf(true, false), metas.map { it.ok })
        assertEquals(listOf("new"), s.loadGoldens(p.id).map { it.id })
    }

    @Test(expected = IllegalArgumentException::class) fun unsafeGoldenIdRejected() {
        val s = ProjectStore(tmp.root); val p = s.create("p")
        val g = synthGolden("x", 1L, 4.0)
        s.addGolden(p.id, com.fieldaudio.analyzer.compare.Golden("../evil", g.fileName, 1L, g.rate, 0, g.fftN, g.featureVersion, g.durationSec, 0.0, g.env, g.fp))
    }

    /** FFT 设置变了的金样标"需要重新登记"（spec §5.4，Important #4）。 */
    @Test fun differentFftFlagged() {
        val s = ProjectStore(tmp.root); val p = s.create("p")
        val g = synthGolden("x", 1L, 4.0)
        s.addGolden(p.id, com.fieldaudio.analyzer.compare.Golden("x", g.fileName, 1L, g.rate, 0, 1024, g.featureVersion, g.durationSec, 0.0, g.env, g.fp))
        assertEquals(listOf(false), s.list().single().goldens.map { it.ok })
        assertEquals(emptyList<String>(), s.loadGoldens(p.id).map { it.id })
    }

    /** 登记过程中项目被删：不能重新建出没有 project.json 的孤儿目录。 */
    @Test fun addGoldenToDeletedProjectLeavesNoOrphan() {
        val s = ProjectStore(tmp.root); val p = s.create("p")
        s.delete(p.id)
        try { s.addGolden(p.id, synthGolden("x", 1L, 4.0)); org.junit.Assert.fail("should throw") } catch (_: java.io.IOException) {}
        assertFalse(File(tmp.root, p.id).exists())
    }

    /** project.json 里一条金样记录坏了：项目照常列出，这条标"需要重新登记"。 */
    @Test fun malformedGoldenEntryFlaggedNotFatal() {
        val s = ProjectStore(tmp.root); val p = s.create("p")
        s.addGolden(p.id, synthGolden("a", 1L, 4.0))
        val f = File(tmp.root, "${p.id}/project.json")
        val o = org.json.JSONObject(f.readText())
        o.getJSONArray("goldens").put(org.json.JSONObject().put("id", "bad")).put(42)
        f.writeText(o.toString())
        val metas = ProjectStore(tmp.root).list().single().goldens
        assertEquals(listOf("a" to true, "bad" to false, "?" to false), metas.map { it.id to it.ok })
        assertEquals(listOf("a"), ProjectStore(tmp.root).loadGoldens(p.id).map { it.id })
        ProjectStore(tmp.root).removeGolden(p.id, "bad")
        ProjectStore(tmp.root).removeGolden(p.id, "?")
        assertEquals(listOf("a"), ProjectStore(tmp.root).list().single().goldens.map { it.id })
    }
}
