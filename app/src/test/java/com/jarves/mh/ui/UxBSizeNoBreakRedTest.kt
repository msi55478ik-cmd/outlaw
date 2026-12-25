package com.jarves.mh.ui

import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.firstrun.DownloadPhase
import com.jarves.mh.ui.firstrun.FirstRunRuntimeStep
import com.jarves.mh.ui.firstrun.RuntimeDownloadUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * UXB1 (RV-DRFIX14 SHOULD 1 + DR-DRFIX14 NIT C): b1b3998f moved the first-run sizes to localizedFileSize, whose
 * d04_size_* templates had an ordinary space, so « 88 Mo » / « ٨٨ م.ب » could break between number and unit at 150 %,
 * and from 1 000 Mio it read « 1 234 Mo » (no Go step). Renders the REAL first-run step and the real formatter:
 * French uses the same narrow no-break space (U+202F) before « Mo » as before « % », other languages a no-break
 * space (U+00A0), and a value never shows four digits. RED on 61bfa9e9.
 */
@RunWith(AndroidJUnit4::class)
class UxBSizeNoBreakRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val mb = 1_048_576L

    private fun texts(n: SemanticsNode): List<String> =
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap { texts(it) }

    private fun rendered(content: @androidx.compose.runtime.Composable () -> Unit): List<String> {
        compose.setContent(content)
        compose.waitForIdle()
        return texts(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
    }

    private fun downloading() = rendered {
        ScreenshotFrame(dark = false) { FirstRunRuntimeStep(RuntimeDownloadUi(DownloadPhase.DOWNLOADING, 88 * mb, 212 * mb, 0.1f), 212 * mb, {}) }
    }

    @Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-notnight-xhdpi")
    @Test fun frenchSizesUseTheSameNarrowNoBreakSpaceAsThePercent() {
        val all = downloading()
        assertTrue("« 88\u202fMo sur 212\u202fMo »: $all", all.any { "88\u202fMo" in it && "212\u202fMo" in it })
        val pct = all.firstNotNullOfOrNull { Regex("""\d+([\u202f\u00a0 ])%""").find(it)?.groupValues?.get(1) }
        assertEquals("one space before « % » and before « Mo »: $all", "\u202f", pct)
    }

    @Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-notnight-xhdpi")
    @Test fun arabicSizesKeepNumberAndUnitTogether() {
        val all = downloading()
        assertTrue("« ٨٨\u00a0م.ب من ٢١٢\u00a0م.ب »: $all", all.any { "٨٨\u00a0م.ب" in it && "٢١٢\u00a0م.ب" in it })
    }

    @Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-notnight-xhdpi")
    @Test fun neverFourDigitsTheNextUnitInstead() {
        val all = rendered {
            androidx.compose.foundation.layout.Column {
                Text(localizedFileSize(1_048_064L)) // 1 023,5 Kio
                Text(localizedFileSize(1_500L * mb)) // 1 500 Mio
                Text(localizedFileSize(999L * 1_024)) // stays in Ko
                Text(localizedFileSize(88 * mb + 300 * 1_024))
            }
        }
        assertEquals(listOf("1\u202fMo", "1,5\u202fGo", "999\u202fKo", "88,3\u202fMo"), all)
    }
}
