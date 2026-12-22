package com.fieldaudio.analyzer.library

import com.fieldaudio.analyzer.project.ProjectStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

class LibraryStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    companion object { val rep by lazy { synthReport(noiseRise(9)) } }

    private fun setup(): Triple<ProjectStore, LibraryStore, String> {
        val ps = ProjectStore(tmp.root); val p = ps.create("p")
        return Triple(ps, LibraryStore(ps), p.id)
    }

    private fun newSample(labels: Set<String>, note: String = "") = NewSample(labels, note, "ng.wav", "base.wav", 48000, 0.12, rep)

    @Test fun typesCrudAndOkFixed() {
        val (_, lib, id) = setup()
        assertEquals(listOf(OK_TYPE), lib.types(id).map { it.id })
        val t = lib.createType(id, "底噪大")
        assertEquals(t, lib.createType(id, "底噪大"))
        lib.renameType(id, t.id, "底噪偏大")
        assertEquals(listOf("OK（无缺陷）", "底噪偏大"), lib.types(id).map { it.name })
        for (op in listOf<() -> Unit>({ lib.renameType(id, OK_TYPE, "x") }, { lib.deleteType(id, OK_TYPE) }, { lib.mergeTypes(id, OK_TYPE, t.id) })) {
            try { op(); fail("OK must be fixed") } catch (_: IllegalArgumentException) {}
        }
        lib.deleteType(id, t.id)
        assertEquals(listOf(OK_TYPE), lib.types(id).map { it.id })
    }

    @Test fun addListRelabelDelete() {
        val (ps, lib, id) = setup()
        val t = lib.createType(id, "底噪大")
        lib.addSample(id, newSample(setOf(t.id), "备注"), "s1", 1L)
        lib.addSample(id, newSample(setOf(OK_TYPE)), "s2", 2L)
        val again = LibraryStore(ps).samples(id)
        assertEquals(listOf("s1", "s2"), again.map { it.sample.id })
        val f = defectFeatures(rep)
        val got = again[0].sample.features
        for (i in f.indices) assertTrue("dim $i", f[i] == got[i] || (f[i].isNaN() && got[i].isNaN()))
        assertEquals("备注", again[0].note); assertEquals("ng.wav", again[0].ngName); assertFalse(again[0].stale)
        assertTrue(File(ps.projectDir(id), "library/samples/s1.png").isFile)
        try { lib.deleteType(id, t.id); fail("in use") } catch (_: IllegalStateException) {}
        lib.relabel(id, "s1", setOf(OK_TYPE))
        assertEquals(setOf(OK_TYPE), lib.samples(id)[0].sample.labels)
        lib.deleteSample(id, "s2")
        assertEquals(listOf("s1"), lib.samples(id).map { it.sample.id })
        assertFalse(File(ps.projectDir(id), "library/samples/s2.png").exists())
    }

    @Test fun mergeTypesRemapsSamples() {
        val (_, lib, id) = setup()
        val a = lib.createType(id, "A"); val b = lib.createType(id, "B")
        lib.addSample(id, newSample(setOf(a.id)), "s1", 1L); lib.addSample(id, newSample(setOf(b.id)), "s2", 2L)
        lib.mergeTypes(id, a.id, b.id)
        assertEquals(listOf(setOf(b.id), setOf(b.id)), lib.samples(id).map { it.sample.labels })
        assertFalse(lib.types(id).any { it.id == a.id })
    }

    @Test fun staleSampleKeptButNotMatchable() {
        val (ps, lib, id) = setup()
        lib.addSample(id, newSample(setOf(OK_TYPE)), "s1", 1L)
        val f = File(ps.projectDir(id), "library/samples/s1.json")
        val o = org.json.JSONObject(f.readText()); o.put("featureVersion", 0); f.writeText(o.toString())
        assertTrue(lib.samples(id).single().stale)
        assertTrue(lib.matchable(id).isEmpty())
    }

    @Test fun corruptSampleSkipped() {
        val (ps, lib, id) = setup()
        lib.addSample(id, newSample(setOf(OK_TYPE)), "s1", 1L); lib.addSample(id, newSample(setOf(OK_TYPE)), "s2", 2L)
        RandomAccessFile(File(ps.projectDir(id), "library/samples/s1.json"), "rw").use { it.setLength(it.length() / 2) }
        assertEquals(listOf("s2"), lib.samples(id).map { it.sample.id })
    }

    @Test fun addToDeletedProjectFails() {
        val (ps, lib, id) = setup()
        ps.delete(id)
        try { lib.addSample(id, newSample(setOf(OK_TYPE)), "s1", 1L); fail("should throw") } catch (_: IOException) {}
        assertFalse(File(tmp.root, id).exists())
    }

    @Test fun unknownTypeRejected() {
        val (ps, lib, id) = setup()
        val t = lib.createType(id, "A"); lib.deleteType(id, t.id)
        for (labels in listOf(setOf(t.id), emptySet())) {
            try { lib.addSample(id, newSample(labels), "s1", 1L); fail("should reject $labels") } catch (_: IllegalArgumentException) {}
        }
        assertTrue((File(ps.projectDir(id), "library/samples").listFiles() ?: emptyArray()).isEmpty())
    }

    /** 缺陷库与项目存储共用一把锁：删项目 / 导入时库操作必须等着（Final Important #1）。 */
    @Test fun sharesProjectStoreLock() {
        val (ps, lib, id) = setup()
        val done = java.util.concurrent.CountDownLatch(1)
        val t: Thread
        synchronized(ps) {
            t = Thread { lib.createType(id, "A"); done.countDown() }.also { it.start() }
            assertFalse("library op must wait for the project store lock", done.await(300, java.util.concurrent.TimeUnit.MILLISECONDS))
        }
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS)); t.join()
    }

    /** 两个 LibraryStore 实例（界面的和导入用的）互斥。 */
    @Test fun twoInstancesExclude() {
        val (ps, lib, id) = setup()
        val other = LibraryStore(ps)
        val done = java.util.concurrent.CountDownLatch(1)
        synchronized(ps) {
            Thread { other.types(id); done.countDown() }.start()
            assertFalse(done.await(300, java.util.concurrent.TimeUnit.MILLISECONDS))
        }
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS)); lib.types(id)
    }
}
