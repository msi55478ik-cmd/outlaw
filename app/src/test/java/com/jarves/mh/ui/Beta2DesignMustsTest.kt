package com.jarves.mh.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.connect.CustomConnector
import com.jarves.mh.ui.connect.CustomConnectorPage
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.obsidian.SmartTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
    val out = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
    return out.single()
}

/** beta2 gauntlet design MUSTs 1-4 and the audit-B copy fix, on Guest's 360 dp width. RED on 3182eacd. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Beta2DesignMustsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun supprimerIsWholeOnTheCustomConnectorPage() {
        val x = CustomConnector("api-example-com", "Factures", "https://api.example.com", "X-Api-Key", "", 0L)
        compose.setContent { ScreenshotFrame(false) { CustomConnectorPage(listOf(x), busy = false, message = null, onSave = {}, onTest = {}, onRemove = {}, onBack = {}) } }
        for (label in listOf(ctx.getString(R.string.cb2_vault_delete), ctx.getString(R.string.cb2_test))) {
            val l = compose.onNodeWithText(label, useUnmergedTree = true).layout()
            assertEquals("« $label » on one line", 1, l.lineCount)
            assertFalse("« $label » not ellipsised", l.isLineEllipsized(0))
            val node = compose.onNodeWithText(label, useUnmergedTree = true).getBoundsInRoot()
            assertFalse("« $label » not clipped: text ${l.size} vs paragraph ${l.multiParagraph.width} / node $node", l.hasVisualOverflow)
        }
    }

    @Test fun theStatusChipKeepsItsVerbWithALongName() {
        assertEquals("Jules", chipName("Jules"))
        assertEquals("Assistante", chipName("Assistante administrative et comptables"))
        assertEquals("W".repeat(16), chipName("W".repeat(40)))
    }

    @Test fun aLongAgentNameStaysClearOfTheHeaderButtons() {
        // The longest name the agent settings accept (40 characters), in the widest letter.
        val long = PersonalAgent(id = "a1", name = "W".repeat(40), role = "r", mascot = AgentMascot.JULES.name)
        compose.setContent { ScreenshotFrame(false) { AgentChatHeader(long, running = false, verb = ChatPolish.Verb.CHECKS, onBack = {}, backLabel = "Retour", onName = {}) } }
        val width = compose.onRoot().getBoundsInRoot().right
        val name = compose.onNodeWithTag(AGENT_HEADER_NAME_TAG, useUnmergedTree = true)
        val b = name.getBoundsInRoot()
        assertTrue("left edge ${b.left} clear of ‹ (10 + 44 dp)", b.left >= 54.dp)
        assertTrue("right edge ${b.right} clear of the call button (width $width − 54 dp)", b.right <= width - 54.dp)
        assertTrue("ends in « … »", name.layout().isLineEllipsized(0))
    }

    @Test fun aFileStepShowsTheFileName() {
        assertEquals("layout.tsx", toolRowTarget("src/app/(shop)/layout.tsx", SmartTool.Kind.WRITE))
        assertEquals("Main.kt", toolRowTarget("/workspace/app/src/Main.kt", SmartTool.Kind.EDIT))
        assertEquals("npm run build", toolRowTarget("npm run build", SmartTool.Kind.COMMAND))
        assertEquals("./gradlew test", toolRowTarget("./gradlew test", SmartTool.Kind.COMMAND))
    }

    @Test fun theEngineCountComesFromTheEngineList() {
        // Gemini CLI joined the list with the v22-gem merge, Codex with 0.2.1 (Guest, 2 Nov): 10 engines besides Outlaw.
        assertEquals(EngineId.entries.count { it != EngineId.OUTLAW }, EngineId.othersCount)
        assertEquals(10, EngineId.othersCount)
    }
}

/** Design MUST 3: in Arabic the version is an LTR isolate, so the bidi algorithm cannot show « beta2-2.0.0 ». */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-xhdpi")
class Beta2VersionBidiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    /** 2.2 (Guest 11:28): the hero carries no version (only « À propos » does), and a version token stays isolated LTR. */
    @Test fun theVersionIsIsolatedLeftToRight() {
        // Outlaw 0.1.1 final (Guest): the Réglages identity cell is gone; the version lives only in « À propos ».
        assertEquals("\u20662.0.0-beta2\u2069", com.jarves.mh.ui.design.ltrIsolate("2.0.0-beta2"))
    }

    @Test fun anEmptyTokenStaysEmpty() = assertEquals("", com.jarves.mh.ui.design.ltrIsolate(""))
}
