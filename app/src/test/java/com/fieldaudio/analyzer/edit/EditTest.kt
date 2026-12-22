package com.fieldaudio.analyzer.edit

import com.fieldaudio.analyzer.audio.AudioInfo
import com.fieldaudio.analyzer.audio.ByteArraySource
import com.fieldaudio.analyzer.audio.SampleFormat
import com.fieldaudio.analyzer.audio.SampleReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

class EditTest {

    /** 双声道 F32：声道 0 = values，声道 1 = 0。 */
    private fun reader(values: FloatArray): SampleReader {
        val bb = ByteBuffer.allocate(values.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { bb.putFloat(it); bb.putFloat(0f) }
        return SampleReader(ByteArraySource(bb.array()), AudioInfo(48000, 2, SampleFormat.F32, false, 0, values.size.toLong()))
    }

    private fun db(x: Double) = 10.0.pow(x / 20)

    @Test fun gainsStackOnOverlap() {
        val h = EditHistory()
        val ch = EditedChannel(reader(FloatArray(300) { 0.1f }), 0, h)
        h.push(GainEdit(0, 300, 6f))
        h.push(GainEdit(100, 200, 6f))
        val out = FloatArray(300)
        assertEquals(300, ch.read(0, 300, out))
        assertEquals(0.1 * db(12.0), out[150].toDouble(), 1e-5)
        assertEquals(0.1 * db(6.0), out[99].toDouble(), 1e-5)
        assertEquals(0.1 * db(6.0), out[200].toDouble(), 1e-5) // end 不含
        // 从中间开始读，偏移要对
        val part = FloatArray(10)
        ch.read(195, 10, part)
        assertEquals(0.1 * db(12.0), part[4].toDouble(), 1e-5)
        assertEquals(0.1 * db(6.0), part[5].toDouble(), 1e-5)
    }

    @Test fun undoRedo() {
        val h = EditHistory()
        assertFalse(h.canUndo); assertFalse(h.canRedo)
        assertNull(h.undo()); assertNull(h.redo())
        val a = GainEdit(0, 10, 3f); val b = GainEdit(5, 8, -6f); val c = GainEdit(1, 2, 1f)
        h.push(a); h.push(b)
        assertEquals(b, h.undo())
        assertEquals(listOf(a), h.edits)
        assertTrue(h.canRedo)
        assertEquals(b, h.redo())
        assertEquals(listOf(a, b), h.edits)
        h.undo(); h.undo()
        assertFalse(h.canUndo)
        assertTrue(h.canRedo)
        h.push(c)
        assertFalse(h.canRedo)
        assertEquals(listOf(c), h.edits)
    }

    @Test fun countClipsAfterGain() {
        val h = EditHistory()
        val ch = EditedChannel(reader(FloatArray(100_000) { if (it % 2 == 0) 0.6f else -0.6f }), 0, h)
        assertEquals(0L, ch.countClips(0, 100_000))
        h.push(GainEdit(0, 100_000, 6f))
        assertEquals(100_000L, ch.countClips(0, 100_000))
        assertEquals(10L, ch.countClips(50, 60))
        h.undo()
        assertEquals(0L, ch.countClips(0, 100_000))
    }

    @Test fun versionIncrements() {
        val h = EditHistory()
        val v0 = h.version
        h.push(GainEdit(0, 1, 1f)); assertEquals(v0 + 1, h.version)
        h.undo(); assertEquals(v0 + 2, h.version)
        h.redo(); assertEquals(v0 + 3, h.version)
        h.redo(); assertEquals(v0 + 3, h.version) // 没有可重做的，不变
        h.clear(); assertEquals(v0 + 4, h.version)
        assertTrue(h.edits.isEmpty())
    }

    @Test fun otherChannelUnaffectedByReaderChoice() {
        val h = EditHistory()
        h.push(GainEdit(0, 10, 20f))
        val ch1 = EditedChannel(reader(FloatArray(10) { 0.5f }), 1, h)
        val out = FloatArray(10)
        ch1.read(0, 10, out)
        assertTrue(out.all { it == 0f })
    }
}
