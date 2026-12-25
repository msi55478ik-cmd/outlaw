package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX8 (DR-DRFIX6 M2): three back styles — Material ← (Hooks, MCP server, loaded context, approvals, read-only project,
 * Files, diff, onboarding, Android), « ‹ Retour » glued to a left title (Git, MCP) and the chat's « ‹ Projets » with a
 * centred title. Reads the shipped sources. RED on 3f049946 and 4376118f.
 */
class UxAOneBackControlRedTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test fun noMaterialBackArrowAnywhere() {
        val offenders = root.walkTopDown().filter { it.extension == "kt" && "ArrowBack" in it.readText() }.map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun aPushedPageCentresItsTitle() =
        assertTrue("CenteredTitleTopBar(title, subtitle, modifier, navigation, actions)" in root.resolve("com/jarves/mh/ui/design/Components.kt").readText())
}
