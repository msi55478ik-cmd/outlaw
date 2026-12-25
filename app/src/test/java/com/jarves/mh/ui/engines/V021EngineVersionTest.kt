package com.jarves.mh.ui.engines

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 0.2.1 (Guest 2 Nov « ajoute un système pour mettre à jour les moteurs », promised « chaque moteur affiche sa version »):
 * the « Tous les moteurs » list shows each installed engine's own number, plain — and nothing else on screen does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021EngineVersionTest {
    @get:Rule val compose = createComposeRule()

    private fun row(id: EngineId = EngineId.ANTIGRAVITY, version: String? = "1.4.12", installed: Boolean = true, builtIn: Boolean = false, installing: Boolean = false, updating: Boolean = false) =
        EngineRowState(
            id = id, builtIn = builtIn, installed = installed, version = version, pinnedVersion = null, updateTo = null,
            connection = EngineConnection.CONNECTED, active = false, installing = installing, updating = updating, preview = false,
        )

    @Test fun anInstalledEngineShowsItsPlainNumber() {
        assertEquals("\u20661.4.12\u2069", engineInstalledVersion(row()))
        // The CLI's own words around the number are dropped (« codex-cli 0.165.0 » reads « 0.165.0 »).
        assertEquals("\u20660.165.0\u2069", engineInstalledVersion(row(EngineId.CODEX, "codex-cli 0.165.0")))
    }

    @Test fun noNumberWhileItIsNotThereOrMoving() {
        assertNull(engineInstalledVersion(row(installed = false)))
        assertNull(engineInstalledVersion(row(installing = true)))
        assertNull(engineInstalledVersion(row(updating = true)))
        assertNull(engineInstalledVersion(row(EngineId.OUTLAW, version = "0.2.1", builtIn = true)))
        assertNull(engineInstalledVersion(row(version = null)))
        assertNull(engineInstalledVersion(row(version = "inconnue")))
    }

    @Test fun theListRowShowsTheVersionBesideItsState() {
        compose.setContent { PocketTheme { EngineListRow(row(), divider = false, onClick = {}) } }
        compose.onNodeWithText("1.4.12", substring = true).assertIsDisplayed()
    }

    /** 0.2.2 n°3: the engines list AND the engine page's version row (EngineVersionRow.kt) — exactly those two. */
    @Test fun theVersionIsShownOnlyByTheEnginesList() {
        val ui = listOf(File("src/main/java/com/jarves/mh/ui"), File("app/src/main/java/com/jarves/mh/ui")).first { it.isDirectory }
        val uses = ui.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { "engineInstalledVersion(" in it && "fun engineInstalledVersion" !in it && !it.trimStart().startsWith("*") }.map { f.name }
        }.toList()
        assertEquals(setOf("EngineRow.kt", "EngineVersionRow.kt"), uses.toSet())
    }
}
