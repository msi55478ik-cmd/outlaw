package com.jarves.mh.ui.herdr

import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.herdr.Herdr
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.5 ROOT STEER 4 — in the Arabic column a live timer reads in Arabic (« ١٢ ث », never « s 12 ») and every count in the
 * Agents panel uses ONE number format, the locale's (never « ٥ » beside « 1 »).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-xhdpi")
class V025ArabicNumbersTest {
    @get:Rule val compose = createComposeRule()
    private val latinDigit = Regex("[0-9]")
    private val now = 1_800_000_000_000L
    private val agents = listOf(
        Herdr.Agent("w1:p1", "claude", "claude", Herdr.State.TRAVAILLE, 1, "/w/site", "w1"),
        Herdr.Agent("w2:p1", "codex", "codex", Herdr.State.QUESTION, 2, "/w/api", "w2"),
    )

    private fun text(tag: String): String = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }

    @Test fun theTimerSpeaksArabicWithTheLocaleDigits() {
        var shown = ""
        compose.setContent { ScreenshotFrame(false) { shown = herdrElapsed(now, now - 12_000); Text(shown) } }
        compose.waitForIdle()
        assertFalse(shown, latinDigit.containsMatchIn(shown))
        assertFalse(shown, shown.contains(" s") || shown.contains("min") || shown.contains(" h"))
        assertTrue(shown, shown.contains("ث"))
    }

    @Test fun everyChipCountUsesTheSameDigits() {
        compose.setContent { ScreenshotFrame(false) { HerdrAgentsPanel(agents, nowMs = now) } }
        compose.waitForIdle()
        val chips = listOf("all") + Herdr.State.values().map { it.name }
        chips.forEach { s ->
            val t = text(HERDR_CHIP_TAG + s + "_text")
            assertFalse("$s: $t", latinDigit.containsMatchIn(t))
        }
    }
}
