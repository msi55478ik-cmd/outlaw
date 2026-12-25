package com.jarves.mh.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Design loop round 11 (judges r10 + r10b). Each test fails on 1c0f0a361. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h806dp-xhdpi")
class V027DesignLoopR11Test {
    private val main = File("src/main").let { if (it.exists()) it else File("app/src/main") }
    private fun src(p: String) = File(main, "java/com/jarves/mh/ui/$p").readText()

    /** Judges r10 + r10b: header discs at 14 / 10 / 12 / 8.5 dp, a 100 x 40 capsule beside round discs, ☰ bare in light. */
    @Test fun oneHeaderDiscOnTheGutter() {
        val h = src("obsidian/ObsidianChrome.kt").substringAfter("fun ObsidianHeader(").substringBefore("if (wrapTrailing) {")
        assertTrue(h.contains("padding(horizontal = HEADER_ROW_PADDING, vertical = 4.dp)"))
        assertTrue(h.contains("com.jarves.mh.ui.HeaderCircleButton(menuIcon"))
        assertFalse(h.contains("GlassButtonGroup {"))
        assertTrue(src("obsidian/ObsidianChrome.kt").contains("val HEADER_ROW_PADDING = 12.dp"))
        val list = src("myagents/AgentsListB3.kt")
        assertTrue(list.contains("padding(horizontal = com.jarves.mh.ui.obsidian.HEADER_ROW_PADDING, vertical = 4.dp)") && list.contains("com.jarves.mh.ui.HeaderCircleButton(icon, label, onClick, modifier)"))
        assertTrue(src("obsidian/ObsidianDrawer.kt").contains("padding(start = 16.dp, end = HEADER_ROW_PADDING, top = 6.dp, bottom = 6.dp)"))
        // r15: the large-title bar is the chats' 56 dp (LARGE_TITLE_BAR), its disc still on the 16 dp gutter.
        assertTrue(src("design/ios/Navigation.kt").contains("height(LARGE_TITLE_BAR).padding(horizontal = 12.dp, vertical = 4.dp)"))
        assertTrue(src("obsidian/ObsidianMedia.kt").contains("statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp).testTag(LIGHTBOX_TOP_BAR_TAG)"))
        assertTrue(src("poste/PosteComposer.kt").contains("imePadding().padding(horizontal = 16.dp, vertical = 10.dp).testTag(POSTE_COMPOSER_TAG)"))
    }

    /** Judges r10 + r10b: chat_approval's first line cut under the header, no veil. */
    @Test fun chatHeaderStandsOnAPageVeil() {
        assertTrue(src("obsidian/ObsidianChrome.kt").contains(".testTag(HEADER_VEIL_TAG)) {"))
    }

    /** Judges r10 + r10b read « +28 1- » (measured r10: the Arabic face's « − » is 3 dp wide beside a 6 dp « + »). */
    @Test fun countsKeepTheLatinFace() {
        assertTrue(src("theme/OutlawType.kt").contains("val Latin: FontFamily get() = AtelierTheme.sans(Inter)"))
        assertTrue(src("TurnChangesCard.kt").contains("val latin = style.copy(fontFamily = com.jarves.mh.ui.theme.OutlawFonts.Latin)"))
    }

    /** Judges r10 + r10b: a ≈ 300 dp approval card; « Autoriser une fois » tight in its pill. */
    @Test fun shorterApprovalCard() {
        val s = src("approval/ApprovalCardV022.kt")
        assertTrue(s.contains(".distinct().take(2)") && s.contains("if (shown.isEmpty()) TextButton("))
        assertTrue(s.contains("PaddingValues(horizontal = 4.dp), // Design loop r12")) // r12: r11's 10 dp stacked the row
    }

    /** Judges r10 + r10b: grey lines at 24 / 31 dp, 11–42 dp gaps, 13 sp. One rule. */
    @Test fun oneQuietLineRule() {
        val t = src("TurnChangesCard.kt")
        assertTrue(t.contains("testTag(TURN_CHANGES_GLYPH_TAG)") && t.contains("val style = com.jarves.mh.ui.v027.QUIET_META_STYLE")) // r12: the one 13 sp meta style
        val w = src("ChatScreen.kt").substringAfter("private fun WorkSummary(").substringBefore("var expanded by")
        assertTrue(w.contains("modifier = quietLineTuck(),"))
    }

    /** Judges r10 + r10b: 197–292 dp of white above the thread. */
    @Test fun chatFixturesFillTheScreen() {
        val t = File(File("src/test").let { if (it.exists()) it else File("app/src/test") }, "java/com/jarves/mh/ui/ChatGptShots.kt").readText()
        assertTrue(t.substringAfter("private val V027_EARLIER = listOf(").substringBefore("    )\n\n").contains("Le site met longtemps"))
    }
}
