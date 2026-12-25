package com.jarves.mh.ui.obsidian

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.ChatAge
import com.jarves.mh.ui.poste.PosteRow
import com.jarves.mh.ui.poste.RecentGroup
import com.jarves.mh.ui.poste.RowStatus
import com.jarves.mh.ui.poste.RowTone
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 drawer (Guest 6 nov. 11:16 « Retravaille aussi », his screenshot x-refs/guest-bugs-025/retravaille-1116.jpg;
 * references inspi/v025g/drawer-refs/ = ChatGPT and Gemini Android drawers): no placeholder title, one flat list instead
 * of single-item date sections, the rooms and the private messages in the drawer, the new-chat glyph at the top next to the
 * search, a profile / settings row at the foot, long press = Renommer / Épingler / Supprimer, no red dot.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V025DrawerTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val px = 2f
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }
    private fun screenHeight() = compose.onRoot().fetchSemanticsNode().size.height.toFloat()

    private fun row(id: String, title: String, age: ChatAge?, preview: String = "", tone: RowTone = RowTone.Neutral, pinned: Boolean = false) =
        PosteRow(missionId = id, projectId = "p1", title = title, status = RowStatus.Done(null, preview), tone = tone, age = age, preview = preview, pinned = pinned)

    private val guestDrawer = DrawerUi(
        groups = listOf(
            RecentGroup(null, listOf(row("m0", "Moteur physique", null, pinned = true))),
            RecentGroup(ChatAge.TODAY, listOf(row("m1", "Nouvelle conversation", ChatAge.TODAY, preview = "Salut"), row("m2", "Nouvelle conversation", ChatAge.TODAY))),
            RecentGroup(ChatAge.YESTERDAY, listOf(row("m3", "Pas de temps fixe", ChatAge.YESTERDAY, tone = RowTone.Error))),
            RecentGroup(ChatAge.WEEK, listOf(row("m4", "Logo de l’app", ChatAge.WEEK))),
            RecentGroup(ChatAge.EARLIER, listOf(row("m5", "Panier hors ligne", ChatAge.EARLIER))),
        ),
        rooms = listOf(DrawerRoom("g1", "Équipe physique", members = 3)),
        privates = listOf(DrawerPrivate("a1", "Jules")),
        linuxReady = true, agentCount = 3,
    )

    @Test fun untitledChatsAreNamedFromTheirFirstExchangeNeverAPlaceholder() {
        assertEquals("Salut", DrawerTitles.display(row("x", "Nouvelle conversation", null, preview = "Salut")))
        assertEquals("Calcule le pas de temps", DrawerTitles.display(row("x", "New chat", null, preview = "Calcule le pas de temps")))
        assertNull("an empty chat is not listed", DrawerTitles.display(row("x", "Новый чат", null)))
        assertEquals("Panier hors ligne", DrawerTitles.display(row("x", "Panier hors ligne", null, preview = "ok")))
        val long = DrawerTitles.display(row("x", "Nouvelle conversation", null, preview = "Peux-tu calculer le pas de temps\nd’une simulation à 60 images par seconde ?"))!!
        assertTrue("one line, cut: $long", !long.contains('\n') && long.length <= 42)
        compose.setContent { ScreenshotFrame(true) { ObsidianDrawerContent(guestDrawer, DrawerActions()) } }
        compose.waitForIdle()
        assertFalse("no placeholder title: ${texts()}", texts().any { it == "Nouvelle conversation" })
        assertTrue(texts().contains("Salut"))
    }

    @Test fun oneFlatListNotSingleItemDateSections() {
        compose.setContent { ScreenshotFrame(true) { ObsidianDrawerContent(guestDrawer, DrawerActions()) } }
        compose.waitForIdle()
        val t = texts()
        listOf("Aujourd’hui", "Hier", "Cette semaine", "Plus ancien").forEach { assertFalse("no « $it » section: $t", t.contains(it)) }
        assertTrue("pinned on top: $t", t.contains("Épinglées"))
        assertTrue("one « Discussions » list: $t", t.contains("Discussions"))
        assertTrue(t.indexOf("Moteur physique") < t.indexOf("Pas de temps fixe"))
    }

    @Test fun roomsAndPrivateMessagesAreInTheDrawer() {
        var opened: String? = null
        var dm: String? = null
        compose.setContent { ScreenshotFrame(true) { ObsidianDrawerContent(guestDrawer, DrawerActions(onOpenRoom = { opened = it }, onOpenPrivate = { dm = it })) } }
        compose.waitForIdle()
        val t = texts()
        assertTrue("Salons: $t", t.contains("Salons") && t.contains("Équipe physique"))
        assertTrue("Messages privés: $t", t.contains("Messages privés") && t.contains("Jules"))
        compose.onAllNodes(hasText("Équipe physique"), useUnmergedTree = true)[0].performClick()
        compose.onAllNodes(hasText("Jules"), useUnmergedTree = true)[0].performClick()
        compose.waitForIdle()
        assertEquals("g1", opened)
        assertEquals("a1", dm)
    }

    @Test fun newChatAtTheTopBesideSearchAndAProfileRowAtTheFoot() {
        compose.setContent { ScreenshotFrame(true) { ObsidianDrawerContent(guestDrawer, DrawerActions()) } }
        compose.waitForIdle()
        val h = screenHeight()
        val newChat = nodes(DRAWER_NEW_CHAT_TAG).single().boundsInRoot
        val search = nodes(DRAWER_SEARCH_BUTTON_TAG).single().boundsInRoot
        assertTrue("new chat at the top: ${newChat.top} of $h", newChat.bottom < h * 0.15f)
        assertTrue("beside the search", kotlin.math.abs(newChat.center.y - search.center.y) / px < 4f && search.right <= newChat.left + 1f)
        assertTrue("search is a capsule, not a lone glyph: ${search.width / px} dp", search.width / px > 150f)
        assertTrue("48 dp target", newChat.height / px >= 47.5f && newChat.width / px >= 47.5f)
        val profile = nodes(DRAWER_SETTINGS_TAG).single().boundsInRoot
        assertTrue("profile row at the foot", profile.top > h * 0.8f)
        assertTrue("a row, not a lone gear: ${profile.width / px} dp", profile.width / px > 200f)
        assertFalse("no « Nouvelle session » pill", texts().contains("Nouvelle session"))
        assertTrue(texts().contains("Réglages"))
    }

    @Test fun longPressOffersRenamePinDelete() {
        var renamed: String? = null
        compose.setContent {
            ScreenshotFrame(true) {
                ObsidianDrawerContent(guestDrawer, DrawerActions(
                    onDeleteSession = { _, _ -> true }, onPinSession = { _, _, _ -> }, onRenameSession = { _, m, title -> renamed = "$m=$title" },
                ))
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasText("Panier hors ligne"), useUnmergedTree = true)[0].performTouchInput { longClick() }
        compose.waitForIdle()
        val t = texts()
        assertTrue("menu: $t", t.contains("Renommer") && t.contains("Épingler") && t.contains("Supprimer"))
        // The dialog is its own window and its field blinks a cursor (never idle): pause the clock, step it, and let the
        // main looper attach the dialog's window between steps.
        compose.mainClock.autoAdvance = false
        compose.onAllNodes(hasText("Renommer"), useUnmergedTree = true)[0].performClick()
        repeat(12) { compose.mainClock.advanceTimeBy(50); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        assertEquals(1, nodes(DRAWER_RENAME_FIELD_TAG).size)
    }

    @Test fun noRedDotTheLiveDotIsTheAccent() {
        val code = File(main, "java/com/jarves/mh/ui/obsidian/ObsidianDrawer.kt").readText()
        assertFalse("no coral dot on a chat row", code.contains("RowTone.Error -> obsidianAccent(ObsidianAccent.CORAL)"))
        assertTrue("the live dot is the spatial accent", code.contains("Spatial.accent("))
        assertFalse("no age sections in the drawer", code.contains("ageLabel(g.age)"))
    }
}
