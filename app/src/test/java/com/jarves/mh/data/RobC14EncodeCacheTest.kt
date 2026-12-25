package com.jarves.mh.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** C14 (whole-app audit): the message JSON cache is bounded by size, and a memory trim empties it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RobC14EncodeCacheTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = AppPreferences(app)

    @After fun done() { File(app.filesDir, "chats/p-c14").deleteRecursively() }

    @Test fun bigMessagesStayUnderTheCharBoundAndATrimEmptiesTheCache() {
        val big = "y".repeat(400_000)
        repeat(4) { chat ->
            prefs.saveMessages("p-c14", "c$chat", (0 until 10).map { ChatMessage(id = "m$chat-$it", fromUser = false, text = big) })
        }
        val (_, chars) = prefs.encodeCacheStats()
        assertTrue("cache holds $chars chars", chars <= AppPreferences.ENCODE_CACHE_MAX_CHARS + 500_000)
        prefs.releaseEncodeCache()
        assertEquals(0 to 0L, prefs.encodeCacheStats())
        // Saving still works after a trim (it re-encodes).
        prefs.saveMessages("p-c14", "c0", listOf(ChatMessage(id = "z", fromUser = true, text = "après")))
        assertEquals(listOf("z"), prefs.loadMessages("p-c14", "c0").map { it.id })
    }
}
