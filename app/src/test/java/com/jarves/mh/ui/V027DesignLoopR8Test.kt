package com.jarves.mh.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Design loop round 8 (judges r6 + r6b + r7). Each test pins one flaw the judges saw and fails on 6f2f838df. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-xhdpi")
class V027DesignLoopR8Test {
    private val main = File("src/main").let { if (it.exists()) it else File("app/src/main") }

    /** Judges r6 + r6b: Arabic titles fell back to a regular weight. The Arabic UI has its own variable face. */
    @Test fun theArabicUiHasItsOwnWeights() {
        assertTrue(File(main, "res/font/noto_sans_arabic_variable.ttf").length() > 100_000)
        assertTrue(File(main, "assets/licenses/NotoSansArabic-OFL.txt").readText().contains("SIL Open Font License"))
        val t = File(main, "java/com/jarves/mh/ui/theme/OutlawTheme.kt").readText()
        assertTrue(t.contains("OutlawFonts.arabicUi = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == \"ar\""))
        com.jarves.mh.ui.theme.OutlawFonts.arabicUi = true
        try { assertTrue(com.jarves.mh.ui.theme.OutlawFonts.Sans != com.jarves.mh.ui.theme.OutlawFonts.Mono) } finally { com.jarves.mh.ui.theme.OutlawFonts.arabicUi = false }
    }

    /** Judges r7 + r7b: the composer sat 12 dp from the edges, the thread 16. One gutter. */
    @Test fun theComposerTakesTheThreadsGutter() {
        val s = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue(s.contains(".padding(start = com.jarves.mh.ui.design.ChatDensity.listGutter, end = com.jarves.mh.ui.design.ChatDensity.listGutter, bottom = 10.dp)"))
        assertTrue(!s.contains(".padding(start = 12.dp, end = 12.dp, bottom = 10.dp),"))
    }

    /** Judges r6b + r7b: Réglages' last group ended under the search capsule. A 72 dp foot. */
    @Test fun settingsEndAboveTheSearch() {
        assertTrue(File(main, "java/com/jarves/mh/ui/SettingsScreen.kt").readText().contains("Spacer(Modifier.height(SETTINGS_SEARCH_FOOT).testTag(SETTINGS_SEARCH_FOOT_TAG))"))
    }
}
