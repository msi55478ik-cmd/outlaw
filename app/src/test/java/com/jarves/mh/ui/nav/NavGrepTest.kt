package com.jarves.mh.ui.nav

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane N acceptance: the 0.4 home chrome is gone for good (user screenshots guest_1..3: bottom tabs
 * Projets/Agent/Paramètres, the Terminal FAB, the « Code depuis ton téléphone » hero).
 */
class NavGrepTest {
    private val main: File = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun src(path: String) = File(main, "java/com/jarves/mh/$path").readText()

    @Test fun appShellHasNoBottomTabsDrawerOrTerminalFab() {
        val app = src("ui/PocketDevApp.kt")
        listOf("NavigationBar(", "RootScreen.", "ExtendedFloatingActionButton(", "QuickTerminalSheet(", "RootScreenHost(").forEach {
            assertFalse("PocketDevApp still has $it", app.contains(it))
        }
        assertTrue(app.contains("OutlawNavHost("))
        assertFalse("WorkspaceTab.navEntries is the 0.4 bottom bar", app.contains("navEntries"))
    }

    @Test fun projectsHeroIsGone() {
        assertFalse(src("ui/ProjectsScreen.kt").contains("R.string.projects_hero_title"))
    }

    @Test fun missionHasNoTabsNorDrawer() {
        val ws = src("ui/WorkspaceScreen.kt")
        listOf("NavigationBar(", "ModalNavigationDrawer(", "ConversationDrawer(", "navEntries").forEach {
            assertFalse("WorkspaceScreen still has $it", ws.contains(it))
        }
        assertFalse(File(main, "java/com/jarves/mh/ui/ConversationDrawer.kt").exists())
    }
}
