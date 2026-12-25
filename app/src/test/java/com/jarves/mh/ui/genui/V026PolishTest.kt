package com.jarves.mh.ui.genui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import com.jarves.mh.runtime.mausbot.MausBotAnswers
import com.jarves.mh.runtime.mausbot.MausBotInbox
import com.jarves.mh.ui.engines.MAUSBOT_INBOX_DIVIDER_TAG
import com.jarves.mh.ui.engines.MAUSBOT_SENT_SP
import com.jarves.mh.ui.engines.MAUSBOT_SENT_TAG
import com.jarves.mh.ui.engines.MausBotInboxList
import com.jarves.mh.ui.engines.V026MausBotRows
import com.jarves.mh.ui.engines.mausBotSentColor
import com.jarves.mh.ui.theme.DarkOutlawColors
import com.jarves.mh.ui.theme.LightOutlawColors
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.2.6 polish pass: the fixes the root and the flawless-ui-ux review asked for, each held by a check. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "fr")
class V026PolishTest {
    @get:Rule val compose = createComposeRule()

    private val program = """
        root = Card([header, filter, kpis, sales])
        header = CardHeader("Ventes", "Semaine")
        ${'$'}week = "s1"
        filter = Select("week", [SelectItem("s1", "Semaine 1"), SelectItem("s2", "Semaine 2")], "Semaine", null, ${'$'}week)
        kpis = Stack([TextContent("12", "large-heavy")], "row")
        sales = BarChart(["Lun"], [Series("Commandes", [12])])
    """.trimIndent()

    @Test fun aDashboardStillBeingWrittenShowsWhatIsComing() {
        compose.setContent { PocketTheme { Column { OpenUiCard(program.substring(0, program.indexOf("kpis =")), streaming = true) } } }
        compose.onNode(hasTestTag(OPENUI_CARD_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(OPENUI_PENDING_TAG), useUnmergedTree = true).assertExists()
    }

    @Test fun aFinishedDashboardHasNoPlaceholder() {
        compose.setContent { PocketTheme { Column { OpenUiCard(program, streaming = false) } } }
        compose.onNode(hasTestTag(OPENUI_CARD_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(OPENUI_PENDING_TAG), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun mausBotRowsAreSeparatedAndSentIsReadable() {
        val v = MausBotInbox.parseView(V026MausBotRows.BODY)
        val rows = MausBotInbox.needsYou(v.rows)
        compose.setContent { PocketTheme { MausBotInboxList(rows, onAnswer = { _, _ -> }, outcomes = mapOf("a1" to MausBotAnswers.Outcome.SENT)) } }
        assertEquals(rows.size - 1, compose.onAllNodes(hasTestTag(MAUSBOT_INBOX_DIVIDER_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNode(hasTestTag(MAUSBOT_SENT_TAG + "a1"), useUnmergedTree = true).assertExists()
        assertTrue(MAUSBOT_SENT_SP >= 12)
        for (c in listOf(LightOutlawColors, DarkOutlawColors)) for (bg in listOf(c.background, c.surface, c.surfaceRaised)) {
            val ratio = contrast(mausBotSentColor(c), bg)
            assertTrue("« Envoyé à » contrast $ratio on ${if (c.isDark) "dark" else "light"}", ratio >= 4.5)
        }
    }

    private fun lum(c: androidx.compose.ui.graphics.Color): Double {
        fun ch(x: Float): Double = if (x <= 0.03928f) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }
    private fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Double {
        val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }
}
