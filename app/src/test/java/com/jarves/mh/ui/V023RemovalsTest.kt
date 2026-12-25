package com.jarves.mh.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.obsidian.DRAWER_TASKS_TAG
import com.jarves.mh.ui.obsidian.DrawerActions
import com.jarves.mh.ui.obsidian.DrawerBento
import com.jarves.mh.ui.obsidian.DrawerUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * 0.2.3 — Guest's removals of 12:14 PM Nov 4 (x-refs/guest-1214/): no bottom bar Chat / Tâches in the Agents space (the
 * tasks move to the ☰ drawer), no « Créer une appli » pill on the empty chat, no dark band behind « Revenir en bas », no
 * « Studio » in the drawer.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V023RemovalsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun main(path: String): String {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        return File(root, "com/jarves/mh/ui/$path").readText()
    }

    @Test fun drawerHasTasksAndNoStudio() {
        var tasks = 0
        compose.setContent { ScreenshotFrame(false) { DrawerBento(DrawerUi(), DrawerActions(onTasks = { tasks++ })) } }
        compose.onNodeWithText("Studio").assertDoesNotExist()
        compose.onNodeWithText("Tâches").assertExists()
        compose.onNodeWithTag(DRAWER_TASKS_TAG).performClick()
        assertEquals(1, tasks)
    }

    @Test fun agentsSpaceHasNoBottomTabBar() {
        val screen = main("myagents/MyAgentsScreen.kt").substringAfter("fun MyAgentsScreen(").substringBefore("\n}\n")
        assertFalse("no Chat / Tâches tab bar", screen.contains("OutlawTabBar("))
    }

    @Test fun emptyChatHasNoCreateAppPill() {
        assertFalse(main("PocketDevApp.kt").contains("onCreateApp = {"))
    }

    @Test fun noDarkBandBehindBackToBottom() {
        assertFalse("no fade band over the chat's last lines", main("ChatScreen.kt").contains("ChatEdgeToEdge.bottomFade("))
    }
}
