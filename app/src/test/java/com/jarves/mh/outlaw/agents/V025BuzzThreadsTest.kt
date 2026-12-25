package com.jarves.mh.outlaw.agents

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.PromptWrap
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 item 5 A + « prendre à part » (Guest 10:59 / 11:00 Nov 6, Buzz): a group message opens a thread (« 2 réponses »
 * under it, a sheet with the replies and its own composer, the agents answer in the thread), and « Prendre à part » takes
 * the thread to a private chat with one agent or a small group (≤ 9).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025BuzzThreadsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    private fun person(id: String, text: String, thread: String? = null, silent: Boolean = false) =
        ChatMessage(id = id, fromUser = true, text = text, brief = PromptWrap("", speaker = "a", silent = silent, thread = thread), auto = silent, autoKind = if (silent) AutoKind.GROUP_TURN else null)
    private fun agent(id: String, text: String) = ChatMessage(id = id, fromUser = false, text = text)

    private val room = listOf(
        person("p1", "On part sur quelle base de données ?"),
        agent("a1", "Postgres."),
        person("t1", "Pourquoi pas SQLite ?", thread = "a1"),
        agent("a2", "SQLite suffit pour un seul appareil."),
        person("t2", "…", thread = "a1", silent = true),
        agent("a3", "D’accord avec Jules."),
        person("p2", "Ok, et le design ?"),
        agent("a4", "Je fais une maquette."),
    )

    @Test fun repliesBelongToTheirThreadAndTheMainLineGoesOn() {
        val idx = BuzzThreads.index(room)
        assertEquals(mapOf("t1" to "a1", "a2" to "a1", "t2" to "a1", "a3" to "a1"), idx)
        assertEquals(listOf("t1", "a2", "a3"), BuzzThreads.replies(room, "a1", idx).map { it.id })
        assertEquals(mapOf("a1" to 3), BuzzThreads.counts(room, idx))
        assertNull(idx["p2"]); assertNull(idx["a4"])
    }

    @Test fun theThreadMarkIsSaved() {
        val w = PromptWrap("x", speaker = "a", thread = "a1")
        assertEquals("a1", PromptWrap.fromJson(w.toJson())?.thread)
        assertNull(PromptWrap.fromJson(PromptWrap("x").toJson())?.thread)
    }

    @Test fun briefAndAside() {
        assertTrue(BuzzThreads.framing("Postgres.", "Mariner").contains("DANS LE FIL"))
        assertEquals(9, BuzzThreads.asideMembers((1..12).map { "m$it" } + "m1").size)
        assertTrue(BuzzThreads.asideGroupName("Une très longue question sur la base de données du projet").length <= 40)
    }

    @Test fun pillAndSheet() {
        var sent: Pair<String, String>? = null
        var aside: List<String>? = null
        val members = listOf(
            com.jarves.mh.outlaw.agents.PersonalAgent(id = "j", name = "Jules", role = "Dev"),
            com.jarves.mh.outlaw.agents.PersonalAgent(id = "m", name = "Mariner", role = "Archi"),
        )
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    com.jarves.mh.ui.buzz.ThreadPill(count = 3, onOpen = {})
                    com.jarves.mh.ui.buzz.ThreadSheetContent(
                        parent = room[1], parentBy = "Mariner", replies = BuzzThreads.replies(room, "a1"), speakers = mapOf("a2" to "j", "a3" to "m"),
                        members = members, onSend = { sent = "a1" to it; true }, onTakeAside = { aside = it; true },
                    )
                }
            }
        }
        compose.onNode(hasText("3 réponses"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("SQLite suffit pour un seul appareil."), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.THREAD_FIELD_TAG), useUnmergedTree = true).performTextInput("Et la synchro ?")
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.THREAD_SEND_TAG), useUnmergedTree = true).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("a1" to "Et la synchro ?", sent)
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.THREAD_ASIDE_TAG), useUnmergedTree = true).performClick()
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.THREAD_ASIDE_MEMBER_TAG + "j"), useUnmergedTree = true).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.THREAD_ASIDE_GO_TAG), useUnmergedTree = true).performClick()
        assertEquals(listOf("j"), aside)
    }

    @Test fun wired() {
        val chat = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("the main line leaves threads out", chat.contains("BuzzThreads.index("))
        assertTrue("« Répondre dans un fil » in the menus", chat.contains("R.string.v025_thread_reply"))
        val bridge = File(main, "com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
        assertTrue(bridge.contains("threadOf: String? = null") && bridge.contains("BuzzThreads.framing(") && bridge.contains("fun takeAside("))
        val app = File(main, "com/jarves/mh/ui/PocketDevApp.kt").readText()
        assertTrue(app.contains("LocalGroupThreads provides"))
    }
}
