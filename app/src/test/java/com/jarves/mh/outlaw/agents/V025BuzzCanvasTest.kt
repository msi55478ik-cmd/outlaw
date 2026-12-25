package com.jarves.mh.outlaw.agents

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 item 5 C (Guest 10:59 Nov 6, Buzz « shared canvas »): one page pinned to the room, read and rewritten by the person
 * and every member (a ```outlaw-canvas``` block, never shown raw), each change a version that can be put back.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025BuzzCanvasTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test fun theBlockIsTheNewPage() {
        val t = "J’ai ajouté la base.\n```outlaw-canvas\n# Plan\n- Base : Postgres\n- Design : maquette\n```"
        assertEquals("# Plan\n- Base : Postgres\n- Design : maquette", BuzzCanvas.of(t))
        assertEquals("J’ai ajouté la base.", BuzzCanvas.strip(t))
        assertNull(BuzzCanvas.of("rien"))
        assertNull(BuzzCanvas.of("```outlaw-canvas\n\n```"))
        assertTrue(BuzzCanvas.rule().contains("outlaw-canvas"))
        assertTrue(BuzzCanvas.brief(null) { "x" }.contains("(vide)"))
        assertTrue(BuzzCanvas.brief(BuzzCanvas.Version("# Plan", "m", 1L)) { if (it == "m") "Mariner" else "?" }.let { it.contains("# Plan") && it.contains("Mariner") })
    }

    @Test fun versionsAreKept() {
        var now = 1_000L
        val s = BuzzCanvas.Store(tmp.root) { now++ }
        assertTrue(s.update("g", "# A", null))
        assertFalse("same page, no version", s.update("g", "# A", "m"))
        assertTrue(s.update("g", "# B", "m"))
        assertEquals(listOf("# A", "# B"), s.history("g").map { it.text })
        assertEquals("m", s.current("g")?.by)
        repeat(30) { s.update("g", "# v$it", null) }
        assertEquals(BuzzCanvas.VERSIONS, s.history("g").size)
        assertNull(s.current("other"))
    }

    @Test fun sheetReadsEditsAndRestores() {
        var now = 1_000L
        val s = BuzzCanvas.Store(tmp.root) { now++ }
        s.update("g", "# Plan\n- Base : Postgres", "m")
        s.update("g", "# Plan\n- Base : SQLite", "j")
        val actions = com.jarves.mh.ui.buzz.RoomCanvasActions(history = { s.history(it) }, save = { g, t -> s.update(g, t, null) })
        val members = listOf(PersonalAgent(id = "j", name = "Jules", role = "Dev"), PersonalAgent(id = "m", name = "Mariner", role = "Archi"))
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    com.jarves.mh.ui.buzz.CanvasUpdatedLine(onOpen = {})
                    com.jarves.mh.ui.buzz.RoomCanvasSheetContent("g", members, actions, onClose = {})
                }
            }
        }
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.CANVAS_LINE_TAG), useUnmergedTree = true).assertHeightIsAtLeast(48.dp)
        compose.onNode(hasText("Modifié par Jules", substring = true), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.CANVAS_RESTORE_TAG), useUnmergedTree = true).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("# Plan\n- Base : Postgres", s.current("g")?.text)
        assertNull("put back by the person", s.current("g")?.by)
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.CANVAS_EDIT_TAG), useUnmergedTree = true).performClick()
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.CANVAS_FIELD_TAG), useUnmergedTree = true).performTextReplacement("# Plan\n- Base : Postgres\n- Sortie : vendredi")
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.CANVAS_SAVE_TAG), useUnmergedTree = true).performClick()
        assertEquals("# Plan\n- Base : Postgres\n- Sortie : vendredi", s.current("g")?.text)
    }

    @Test fun wired() {
        val chat = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue(chat.contains("BuzzCanvas.strip(") && chat.contains("CanvasUpdatedLine(") && chat.contains("RoomCanvasDialog("))
        val bridge = File(main, "com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
        assertTrue("members read the canvas", bridge.contains("BuzzCanvas.brief("))
        assertTrue("a member's block is saved", bridge.contains("BuzzCanvas.of(reply.text)"))
        assertTrue(File(main, "com/jarves/mh/outlaw/agents/BuzzRoom.kt").readText().contains("BuzzCanvas.rule()"))
        assertTrue(File(main, "com/jarves/mh/ui/ChatPolishB2.kt").readText().contains("onCanvas"))
        assertTrue(File(main, "com/jarves/mh/ui/PocketDevApp.kt").readText().contains("LocalRoomCanvas provides"))
    }
}
