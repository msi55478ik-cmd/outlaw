package com.jarves.mh.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ChatTitleSource
import com.jarves.mh.model.ProjectChat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** FL1: typed fields survive a save/load; the cached encoder writes the same transcript. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PersistenceFL1Test {
    private val prefs = AppPreferences(ApplicationProvider.getApplicationContext())

    @Test fun autoKindAndTitleSourceRoundTrip() {
        val fix = ChatMessage(fromUser = true, text = "Automatic verification failed.", auto = true, autoKind = AutoKind.VERIFY_FIX, autoAttempt = 2, autoMax = 3)
        val resume = ChatMessage(fromUser = true, text = "x", auto = true, autoKind = AutoKind.RESUME)
        prefs.saveMessages("pf", "c1", listOf(fix, resume))
        val back = prefs.loadMessages("pf", "c1")
        assertEquals(AutoKind.VERIFY_FIX, back[0].autoKind)
        assertEquals(2, back[0].autoAttempt)
        assertEquals(3, back[0].autoMax)
        assertEquals(AutoKind.RESUME, back[1].autoKind)

        prefs.saveProjectChats("pf", listOf(ProjectChat(id = "c1", title = "Page login", titleSource = ChatTitleSource.GENERATED)))
        assertEquals(ChatTitleSource.GENERATED, prefs.loadProjectChats("pf").single().titleSource)
    }

    @Test fun legacyDefaultTitlesAreRecognisedOnceAtLoad() {
        val dir = java.io.File(ApplicationProvider.getApplicationContext<android.content.Context>().filesDir, "chats/legacy").apply { mkdirs() }
        java.io.File(dir, "index.json").writeText(
            """[{"id":"a","title":"New chat","createdAtMillis":1,"updatedAtMillis":3},""" +
                """{"id":"b","title":"Nouvelle discussion","createdAtMillis":1,"updatedAtMillis":2},""" +
                """{"id":"c","title":"Corrige le login","createdAtMillis":1,"updatedAtMillis":1}]""",
        )
        val chats = prefs.loadProjectChats("legacy").associateBy { it.id }
        assertEquals(ChatTitleSource.DEFAULT, chats["a"]!!.titleSource)
        assertEquals(ChatTitleSource.PROMPT, chats["c"]!!.titleSource)
    }

    @Test fun cachedEncodingWritesTheLatestVersionOfAChangedMessage() {
        val done = ChatMessage(fromUser = false, text = "finished")
        var live = ChatMessage(id = "live", fromUser = false, text = "par")
        prefs.saveMessages("pf2", "c", listOf(done, live))
        live = live.copy(text = "partial answer, longer now")
        prefs.saveMessages("pf2", "c", listOf(done, live))
        val back = prefs.loadMessages("pf2", "c")
        assertEquals(listOf("finished", "partial answer, longer now"), back.map { it.text })
    }
}
