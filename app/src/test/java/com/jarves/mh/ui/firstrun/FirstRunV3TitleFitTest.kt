package com.jarves.mh.ui.firstrun

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Round 2 (critic CRITIC_ONB_R1 M1): the « Recommandé » tag sat beside the option title and squeezed « Coller une clé
 * API » onto 2–3 lines. The title now has the full width (tag under it): one line at 100 % on a 360 dp phone, in the
 * three longest Latin/Cyrillic locales.
 */
@RunWith(AndroidJUnit4::class)
abstract class FirstRunV3TitleFitTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun lineCount(text: String): Int {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.first().lineCount
    }

    @Test fun keyOptionTitleIsOneLine() {
        val title = ApplicationProvider.getApplicationContext<Context>().getString(R.string.onb3_ai_key_title)
        compose.setContent {
            ScreenshotFrame(dark = true) { FirstRunAiChoice(AiPath.KEY, {}, "", {}, null, FirstRunAccount.CLAUDE, {}, {}, {}, {}) }
        }
        assertEquals("« $title » lines", 1, lineCount(title))
    }

    @Test fun accountOptionTitleIsOneLine() {
        val title = ApplicationProvider.getApplicationContext<Context>().getString(R.string.onb3_ai_account_title)
        compose.setContent {
            ScreenshotFrame(dark = true) { FirstRunAiChoice(AiPath.ACCOUNT, {}, "", {}, null, FirstRunAccount.CLAUDE, {}, {}, {}, {}) }
        }
        assertEquals("« $title » lines", 1, lineCount(title))
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class FirstRunV3TitleFitFrTest : FirstRunV3TitleFitTest()

@Config(sdk = [35], qualifiers = "ru-w360dp-h806dp-xhdpi")
class FirstRunV3TitleFitRuTest : FirstRunV3TitleFitTest()

@Config(sdk = [35], qualifiers = "es-w360dp-h806dp-xhdpi")
class FirstRunV3TitleFitEsTest : FirstRunV3TitleFitTest()
