package com.fieldaudio.analyzer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenQueueTest {
    @Test fun admitCountsFilesStillQueuedOrDecoding() {
        val q = OpenQueue()
        // 已开 8 个，先选 2 个：都收下（还在解码，没进 roster）
        assertEquals(2, q.admit(requested = 2, openCount = 8))
        // 解码期间又选 2 个：已经满了，全部忽略
        assertEquals(0, q.admit(requested = 2, openCount = 8))
        q.done(); q.done()
        assertEquals(2, q.admit(requested = 5, openCount = 8))
    }

    @Test fun pendingPcmCountsAsQueued() {
        val q = OpenQueue()
        assertEquals(3, q.admit(requested = 3, openCount = 5))
        assertEquals(2, q.admit(requested = 4, openCount = 5))
    }
}
