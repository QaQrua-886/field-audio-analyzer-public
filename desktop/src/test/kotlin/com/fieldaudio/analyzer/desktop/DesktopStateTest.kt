package com.fieldaudio.analyzer.desktop

import com.fieldaudio.analyzer.compare.Sensitivity
import com.fieldaudio.analyzer.project.ImportMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopStateTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun firstRunGuideIsPrivateAndReplayable() = runTest {
        val ws = Workspace(tmp.newFolder())
        val first = state(ws)
        assertNotNull(first.guide)
        first.guide!!.step = 3
        first.closeGuide()
        advanceUntilIdle()
        val again = state(ws)
        assertNull(again.guide)
        again.startGuide()
        assertEquals(0, again.guide!!.step)
        assertTrue(again.projects.isEmpty() && again.items.isEmpty())
        assertTrue(again.holds.entries.isEmpty())
    }

    private fun TestScope.state(ws: Workspace = Workspace(tmp.newFolder())): DesktopState {
        val d = StandardTestDispatcher(testScheduler)
        return DesktopState(ws, this, d, d).also { advanceUntilIdle() }
    }

    private fun f(name: String, sig: (Double) -> Double) = wav(tmp.root, name, sig = sig)
    private fun noise(i: Long) = f("noise$i.wav", signal(20 + i, noiseDb = -50.0))
    private fun hum(i: Long) = f("hum$i.wav", signal(30 + i, humDb = -40.0))

    private fun DesktopState.item(file: File) = items.first { it.file == file }

    /** 项目 P：3 个金样；库里底噪大 / 嗡声各 2 条。返回（底噪类型 ID，嗡声类型 ID）。 */
    private fun TestScope.setup(s: DesktopState): Pair<String, String> {
        s.createProject("P"); advanceUntilIdle()
        s.registerGoldens((1L..3L).map { f("ok$it.wav", signal(it)) }); advanceUntilIdle()
        assertEquals(3, s.currentProject!!.goldens.count { it.ok })
        s.createType("底噪大"); s.createType("嗡声"); advanceUntilIdle()
        val nt = s.libraryTypes.first { it.name == "底噪大" }.id; val ht = s.libraryTypes.first { it.name == "嗡声" }.id
        val ns = listOf(noise(0), noise(1)); val hs = listOf(hum(0), hum(1))
        s.addFiles(ns + hs); s.analyzeAll(); advanceUntilIdle()
        s.addToLibrary(ns.map { s.item(it) }, setOf(nt), ""); s.addToLibrary(hs.map { s.item(it) }, setOf(ht), ""); advanceUntilIdle()
        assertEquals(4, s.librarySamples.size)
        s.items.toList().forEach { s.removeItem(it) }
        return nt to ht
    }

    @Test fun analyzeAllFillsReportsAndMatches() = runTest {
        val s = state(); val (nt, ht) = setup(s)
        val n9 = noise(9); val h9 = hum(9)
        s.addFiles(listOf(n9, h9, n9)); assertEquals(2, s.items.size)
        assertEquals(RefMode.GOLDEN, s.refMode)
        s.analyzeAll(); advanceUntilIdle()
        assertTrue(s.items.all { it.state == ItemState.DONE && it.matchReady })
        assertEquals(nt, s.item(n9).match!!.guesses.first().typeId)
        assertEquals(ht, s.item(h9).match!!.guesses.first().typeId)
        assertNull(s.progress)
    }

    @Test fun batchAddToLibrary() = runTest {
        val s = state(); s.createProject("P"); advanceUntilIdle()
        s.chooseBaseline(f("base.wav", signal(1))); s.createType("A"); advanceUntilIdle()
        val bad = tmp.newFile("bad.mp3").also { it.writeText("ID3 nope") }
        s.addFiles(listOf(noise(0), noise(1), bad)); s.analyzeAll(); advanceUntilIdle()
        assertEquals(ItemState.FAILED, s.item(bad).state)
        val t = s.libraryTypes.first { it.name == "A" }.id
        s.addToLibrary(s.items, setOf(t), "批量"); advanceUntilIdle()
        assertEquals(2, s.librarySamples.size)
        assertTrue(s.librarySamples.all { it.sample.labels == setOf(t) && it.note == "批量" })
        assertEquals("已加入缺陷库 2 条（共 2 条）", s.message)
    }

    @Test fun cancelLeavesNoRunning() = runTest {
        val s = state(); s.chooseBaseline(f("base.wav", signal(1)))
        s.addFiles(listOf(noise(0), noise(1), hum(0))); s.analyzeAll(); runCurrent()
        s.cancel(); advanceUntilIdle()
        assertTrue(s.items.none { it.state == ItemState.QUEUED || it.state == ItemState.RUNNING })
        assertNull(s.progress)
    }

    @Test fun switchProjectDropsStaleMatch() = runTest {
        val ws = Workspace(tmp.newFolder()); val q = ws.projects.create("Q")
        val s = state(ws); setup(s)
        val n9 = noise(9); s.addFiles(listOf(n9)); s.analyzeAll(); advanceUntilIdle()
        assertNotNull(s.item(n9).match)
        s.deleteSample(s.librarySamples.first().sample.id) // 触发对 P 的重算
        s.switchProject(q.id)
        assertFalse(s.item(n9).matchReady)
        advanceUntilIdle()
        // 切换项目后结果作废：P 那次待算的匹配不会写回来
        val it9 = s.item(n9)
        assertEquals(ItemState.QUEUED, it9.state); assertNull(it9.report); assertNull(it9.match); assertFalse(it9.matchReady)
        assertEquals("已切换项目，文件需重新分析", s.message)
    }

    @Test fun phonePackRoundTripSameMatch() = runTest {
        val a = state(); setup(a)
        val n9 = noise(9); a.addFiles(listOf(n9)); a.analyzeAll(); advanceUntilIdle()
        val pack = File(tmp.root, "P.faproj.zip"); a.exportProject(pack); advanceUntilIdle()
        assertTrue(pack.length() > 0)
        val b = state(); b.importProject(pack); advanceUntilIdle()
        assertEquals("P", b.currentProject!!.name); assertEquals(4, b.librarySamples.size)
        b.addFiles(listOf(n9)); b.analyzeAll(); advanceUntilIdle()
        val ga = a.item(n9).match!!.guesses; val gb = b.item(n9).match!!.guesses
        assertEquals(ga.map { it.typeId to it.similarity }, gb.map { it.typeId to it.similarity })
        b.importProject(pack); advanceUntilIdle()
        assertNotNull(b.pendingImport)
        b.resolveImport(ImportMode.MERGE); advanceUntilIdle()
        assertNull(b.pendingImport); assertEquals(1, b.projects.size); assertEquals(4, b.librarySamples.size)
    }

    @Test fun badFileInBatchDoesNotStopOthers() = runTest {
        val s = state(); s.chooseBaseline(f("base.wav", signal(1)))
        val bad = tmp.newFile("x.mp3").also { it.writeText("ID3 not audio") }
        val good = noise(0)
        s.addFiles(listOf(bad, good)); s.analyzeAll(); advanceUntilIdle()
        assertEquals(ItemState.FAILED, s.item(bad).state)
        assertTrue(s.item(bad).error!!.contains("请先用 Audition 转成 WAV"))
        assertEquals(ItemState.DONE, s.item(good).state)
        assertTrue("无项目时没有匹配", s.item(good).matchReady && s.item(good).match == null)
    }
    @Test fun switchProjectMidAnalysisLeavesNoOldResults() = runTest {
        val ws = Workspace(tmp.newFolder()); val q = ws.projects.create("Q")
        val s = state(ws); val (nt, _) = setup(s)
        val files = listOf(noise(7), noise(8), noise(9)); s.addFiles(files)
        s.analyzeAll(); runCurrent()
        s.switchProject(q.id); advanceUntilIdle()
        assertTrue("切换后没有按旧项目算出的结果", s.items.none { it.state == ItemState.DONE || it.report != null })
        assertTrue(s.items.all { it.state == ItemState.QUEUED })
        assertNull(s.progress)
        // 切回 P 再分析：正常
        s.switchProject(ws.projects.list().first { it.name == "P" }.id); advanceUntilIdle()
        s.analyzeAll(); advanceUntilIdle()
        assertTrue(s.items.all { it.state == ItemState.DONE })
        assertEquals(nt, s.item(files[0]).match!!.guesses.first().typeId)
    }

    @Test fun addToLibraryRefusesItemsFromOtherProject() = runTest {
        val ws = Workspace(tmp.newFolder()); val q = ws.projects.create("Q")
        val s = state(ws); setup(s)
        val n9 = noise(9); s.addFiles(listOf(n9)); s.analyzeAll(); advanceUntilIdle()
        val stale = s.items.toList()
        s.switchProject(q.id); s.createType("X"); advanceUntilIdle()
        s.addToLibrary(stale, setOf(s.libraryTypes.first().id), ""); advanceUntilIdle()
        assertEquals(0, s.librarySamples.size)
    }

    @Test fun stereoSplitFlowsThroughMatchingAndLibrary() = runTest {
        val s = state()
        s.createProject("P"); advanceUntilIdle()
        val st = File(tmp.root, "st.wav").also { writeTestWav(it, 48000, 10.0, signal(1), signal(2, humDb = -40.0)) }
        val original = st.readBytes()
        s.chooseBaseline(st)
        s.addFiles(listOf(st, st))
        s.analyzeAll(); advanceUntilIdle()
        assertEquals(listOf("st_L.wav", "st_R.wav"), s.items.map { it.name })
        assertTrue(s.items.all { it.state == ItemState.DONE && it.matchReady && it.channels == 1 && it.baseName == it.name })
        assertNotSame(s.items.first().report, s.items.last().report)
        s.addToLibrary(s.items, setOf("ok"), ""); advanceUntilIdle()
        assertEquals(setOf("st_L.wav", "st_R.wav"), s.librarySamples.map { it.ngName }.toSet())
        val halves = s.items.map { it.file }
        assertTrue(halves.all { it.isFile })
        s.removeItem(s.items.first())
        assertFalse(halves.first().exists())
        s.addFiles(listOf(st)); advanceUntilIdle()
        assertEquals(2, s.items.size)
        s.dispose()
        assertFalse(halves.last().exists())
        assertArrayEquals(original, st.readBytes())
    }

    @Test fun stereoAgainstGoldenMatchesLeftAndRightIndependently() = runTest {
        val s = state()
        val (noiseType, humType) = setup(s)
        val st = File(tmp.root, "pair.wav").also {
            writeTestWav(it, 48000, 10.0, signal(29, noiseDb = -50.0), signal(39, humDb = -40.0))
        }
        s.addFiles(listOf(st)); advanceUntilIdle()
        assertEquals(2, s.items.size)
        s.analyzeAll(); advanceUntilIdle()
        assertEquals(listOf(noiseType, humType), s.items.map { it.match!!.guesses.first().typeId })
        assertEquals(s.items.map { it.match!!.image }.toString(), listOf(noiseType, humType),
            s.items.map { it.match!!.image?.guess?.typeId })
        s.dispose()
    }

    @Test fun stereoGoldensRegisterBoth() = runTest {
        val s = state(); s.createProject("P"); advanceUntilIdle()
        val st = File(tmp.root, "st.wav").also { writeTestWav(it, 48000, 10.0, signal(1), signal(2)) }
        s.registerGoldens(listOf(st)); advanceUntilIdle()
        assertEquals(setOf("st_L.wav", "st_R.wav"), s.currentProject!!.goldens.map { it.fileName }.toSet())
    }

    /** 手动推进的调度器：计算任务排队，测试一个一个放行。 */
    private class ManualDispatcher : CoroutineDispatcher() {
        private val q = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { q.addLast(block) }
        fun runOne(): Boolean { val r = q.removeFirstOrNull() ?: return false; r.run(); return true }
    }

    private class Manual(val s: DesktopState, val m: ManualDispatcher, val opened: MutableList<WavInput>)

    private fun TestScope.manual(ws: Workspace = Workspace(tmp.newFolder())): Manual {
        val d = StandardTestDispatcher(testScheduler); val m = ManualDispatcher(); val opened = ArrayList<WavInput>()
        val s = DesktopState(ws, this, d, m) { f -> openWav(f).also { opened += it } }
        advanceUntilIdle()
        return Manual(s, m, opened)
    }

    private fun TestScope.drain(m: ManualDispatcher) { do { advanceUntilIdle() } while (m.runOne()) }

    @Test fun baselineClosedWhenCancelledRightAfterRefBuilt() = runTest {
        val (s, m, opened) = manual().let { Triple(it.s, it.m, it.opened) }
        s.chooseBaseline(f("base.wav", signal(1))); s.addFiles(listOf(noise(0)))
        s.analyzeAll(); runCurrent()
        assertTrue("参照已建好", m.runOne())
        s.cancel(); drain(m)
        assertTrue(opened.isNotEmpty())
        assertTrue("取消后所有 WAV 都已关闭", opened.none { it.isOpen })
    }

    @Test fun quickRestartNeverShowsCancelled() = runTest {
        val (s, m) = manual().let { it.s to it.m }
        s.chooseBaseline(f("base.wav", signal(1))); s.addFiles(listOf(noise(0), noise(1)))
        s.analyzeAll(); runCurrent()
        s.analyzeAll(); runCurrent()
        m.runOne(); runCurrent() // 旧的一批收尾
        assertTrue(s.items.none { it.state == ItemState.CANCELLED })
        drain(m)
        assertTrue(s.items.all { it.state == ItemState.DONE })
    }

    @Test fun removedQueuedItemIsSkipped() = runTest {
        val (s, m, opened) = manual().let { Triple(it.s, it.m, it.opened) }
        s.chooseBaseline(f("base.wav", signal(1)))
        val a = noise(0); val b = noise(1); s.addFiles(listOf(a, b))
        s.analyzeAll(); runCurrent()
        val gone = s.item(b); s.removeItem(gone)
        drain(m)
        assertEquals(ItemState.DONE, s.item(a).state)
        assertNull(gone.report)
        assertTrue("移除的文件没有被打开分析", opened.none { it.file.absoluteFile == b.absoluteFile })
    }

    @Test fun itemKeepsAnalysisSensitivity() = runTest {
        val s = state(); s.chooseBaseline(f("base.wav", signal(1)))
        val n = noise(0); s.addFiles(listOf(n)); s.analyzeAll(); advanceUntilIdle()
        s.setSensitivity(Sensitivity.HIGH)
        assertEquals(Sensitivity.MID, s.item(n).sensitivity)
    }

    @Test fun repeatedSameMessageBumpsSeq() = runTest {
        val s = state(); val before = s.messageSeq
        s.createType("x"); s.createType("x"); advanceUntilIdle()
        assertEquals("先新建项目", s.message)
        assertEquals(before + 2, s.messageSeq)
    }

    @Test fun noUsableGoldensIsAMessage() = runTest {
        val ws = Workspace(tmp.newFolder())
        val s = state(ws); s.createProject("P"); advanceUntilIdle()
        s.registerGoldens((1L..3L).map { f("ok$it.wav", signal(it)) }); advanceUntilIdle()
        val pid = s.currentProject!!.id
        ws.projects.loadGoldens(pid).forEach { ws.projects.removeGolden(pid, it.id) } // 界面还以为有金样
        val n = noise(0); s.addFiles(listOf(n)); s.analyzeAll(); advanceUntilIdle()
        assertTrue(s.message!!, s.message!!.contains("没有可用的金样"))
        assertEquals(ItemState.QUEUED, s.item(n).state)
        assertNull(s.progress)
    }

    @Test fun disposeDeletesPendingImportDir() = runTest {
        val a = state(); a.createProject("P"); advanceUntilIdle()
        val pack = File(tmp.root, "P.faproj.zip"); a.exportProject(pack); advanceUntilIdle()
        val b = state(); b.createProject("P"); advanceUntilIdle()
        b.importProject(pack); advanceUntilIdle()
        val dir = b.pendingImport!!.dir; assertTrue(dir.exists())
        b.dispose()
        assertFalse("关窗口时删掉解压的临时目录", dir.exists())
        assertNull(b.pendingImport)
    }
}
