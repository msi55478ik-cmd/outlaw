package com.jarves.mh.ui.connect

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Hotfix beta 3.1: Guest asked for Blender in the Connecteurs list. On beta 3 (7e937c75) [LocalApps.entries] is empty,
 * so Connecteurs built from the real registrations has no Blender row (both cases red); now it has one, which opens Blender.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class B3H1BlenderRowTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun blenderIsRegistered() {
        val blender = LocalApps.entries.singleOrNull { it.id == "blender" }
        assertTrue("no Blender entry in LocalApps", blender != null)
        assertEquals("Blender", blender!!.title)
    }

    @Test fun connecteursShowsABlenderRowThatOpensBlender() {
        val opened = mutableListOf<String>()
        val local = LocalApps.entries.map { com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp(it.id, it.title.ifEmpty { "Outils intégrés" }, false) }
        compose.setContent {
            ScreenshotFrame(true) { ConnectorsScreen(ConnectorsUi(localApps = local), onOpen = {}, onBack = {}, onLocalApp = { opened += it }) }
        }
        compose.waitForIdle()
        // Connecteurs' rows are lazy: scroll whichever list holds the row until it is composed.
        val lists = compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())
        for (i in 0 until lists.fetchSemanticsNodes().size) {
            if (runCatching { lists[i].performScrollToNode(hasTestTag("local_blender")) }.isSuccess) break
        }
        compose.waitForIdle()
        val row = compose.onNode(hasTestTag("local_blender"), useUnmergedTree = true)
        row.assertExists()
        compose.onNode(hasText("Blender"), useUnmergedTree = true).assertExists()
        row.performClick()
        compose.waitForIdle()
        assertEquals(listOf("blender"), opened)
    }
}
