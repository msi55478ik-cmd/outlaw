package com.jarves.mh.outlaw.provider.sse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class SseReaderTest {
    @Test
    fun splitsLfCrlfAndLoneCrEvenAcrossReads() {
        val p = SseParser()
        val out = ArrayList<SseEvent>()
        out += p.feed("data: one\r")
        out += p.feed("\n\r\ndata: two\n\ndata: three\r\r")
        assertEquals(listOf("one", "two", "three"), out.map { it.data })
    }

    @Test
    fun skipsCommentsJoinsMultiLineDataAndReadsEventIdRetry() {
        val p = SseParser()
        val out = p.feed(": keep-alive\nevent: message_start\nid: 7\nretry: 3000\ndata: {\"a\":\ndata: 1}\n\n:ping\n\n")
        assertEquals(1, out.size)
        assertEquals("message_start", out[0].event)
        assertEquals("{\"a\":\n1}", out[0].data)
        assertEquals("7", p.lastEventId)
        assertEquals(3000L, p.retryMs)
    }

    @Test
    fun doneMarkerAndFieldWithoutSpace() {
        val out = SseParser().feed("data:[DONE]\n\n")
        assertTrue(out.single().isDone)
    }

    @Test
    fun midEventDropIsNeverDispatchedAndIsReported() {
        val r = SseReader(StringReader("data: ok\n\ndata: {\"half\":"), bufferSize = 4)
        assertEquals("ok", r.next()?.data)
        assertNull(r.next())
        assertTrue(r.endedMidEvent)
    }

    @Test
    fun cleanEndIsNotAMidEventDrop() {
        val r = SseReader(StringReader("data: a\n\n"))
        assertEquals("a", r.next()?.data)
        assertNull(r.next())
        assertFalse(r.endedMidEvent)
    }
}
