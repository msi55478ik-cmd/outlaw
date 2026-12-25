package com.jarves.mh.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.obsidian.DRAWER_AGENTS_TAG
import com.jarves.mh.ui.obsidian.DrawerActions
import com.jarves.mh.ui.obsidian.DrawerUi
import com.jarves.mh.ui.obsidian.ObsidianDrawerContent
import com.jarves.mh.ui.obsidian.ObsidianIdleHero
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.2 « plus pro » (Guest 2026-10-25 21:24Z « Continuer à améliorer plus pro »; MY/PRO_DIRECTION.md): restraint in the
 * chrome. The person's bubble is a neutral tone (never the accent), counts are neutral (no gold fill), the drawer carries no
 * decoration (no mascot faces, no dot on a value), the header's glass is flat (no specular rim or top line), the home's
 * status line says the state only, and nothing of a swipe action is drawn under a chat row at rest.
 * The tags are written as literals so the file compiles on the 2.1 code too (red there by assertion).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FinesseV22ProTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun src(path: String) = File(main, "java/com/jarves/mh/ui/$path").readText()
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }

    @Test fun theHomeSaysTheStateOnceAndCountsNeutrally() {
        compose.setContent { ScreenshotFrame(true) { ObsidianIdleHero() } }
        compose.waitForIdle()
        // beta-4 (Guest 01:37 « Enlève »): no status line, no quick actions, so no counter on the home either.
        assertFalse("no project on the home: ${texts()}", texts().any { it.contains("outlaw-web") })
        assertEquals("no counter on the home", 0, nodes("obsidian-count-badge").size)
        assertFalse("no gold badge on the home", src("obsidian/ObsidianHome.kt").contains("GoldBadge("))
    }

    @Test fun theDrawerHasNoDecorationInItsChrome() {
        val ui = DrawerUi(proposals = 2, linuxReady = true, agentCount = 6, now = 1_792_920_600_000L)
        compose.setContent { ScreenshotFrame(true) { ObsidianDrawerContent(ui, DrawerActions()) } }
        compose.waitForIdle()
        // 0.2.3 (Guest 12:14): Studio — the one row that carried a neutral counter — left the drawer; still never a gold one.
        assertEquals("no counter left once Studio is gone", 0, nodes("obsidian-count-badge").size)
        val bento = src("obsidian/ObsidianDrawer.kt").substringAfter("fun DrawerBento(").substringBefore("\n}\n")
        assertFalse("no mascot faces on the Agents row", bento.contains("Mascot("))
        assertFalse("no gold pill in the drawer's destinations", bento.contains("GoldBadge("))
        assertFalse("the engine's name carries no dot (a value, not a state)", bento.contains("DrawerValue(ui.engineName, dot"))
        assertTrue("the Agents row still says how many", texts().contains("6") && nodes(DRAWER_AGENTS_TAG).size == 1)
        // A swipe action's colour is drawn only while a swipe runs (it bled through the rows' corners at rest).
        val swipe = src("obsidian/ObsidianDrawer.kt").substringAfter("backgroundContent =").substringBefore("Icon(")
        assertTrue("the swipe background is skipped at rest", swipe.contains("SwipeToDismissBoxValue.Settled"))
        // Réglages: the Lucide gear, no Material glyph, no disc.
        val footer = src("obsidian/ObsidianDrawer.kt").substringAfter("private fun DrawerFooter(").substringBefore("\n}\n")
        assertTrue(footer.contains("OutlawIcons.Settings") && !footer.contains("Icons.Outlined.Settings"))
        assertFalse("« Nouvelle session » is tonal, not a c.primary slab", footer.contains("background(c.primary)"))
        // Réglages says something only when it needs attention (critic R1 S3): no « all fine » badge. 0.2.5: the profile
        // row says it in a line under « Réglages ».
        assertTrue("the state line is conditional", footer.contains("if (system != null) Text("))
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test fun thePersonsBubbleIsANeutralToneNotTheAccent() {
        var accent = 0
        compose.setContent {
            ScreenshotFrame(true) {
                accent = OutlawTheme.colors.accent.toArgb()
                WorkspaceScreen(state = workspaceState().copy(themeMode = com.jarves.mh.ui.theme.AppThemeMode.DARK))
            }
        }
        compose.waitForIdle()
        val bounds = nodes(CHAT_USER_BUBBLE_TAG).first().boundsInRoot
        // captureToImage() hangs under Robolectric (PixelCopy): Roborazzi's capture, read back (ScreenshotBase's precedent).
        val file = File("build/tmp/legibility/v22_user_bubble.png")
        compose.onRoot().captureRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        val img = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path)) { "no capture" }
        // Mid-height, just inside the start edge: bubble fill, not text.
        val p = img.getPixel(bounds.left.toInt() + 6, bounds.center.y.toInt())
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        val ar = (accent shr 16) and 0xFF; val ag = (accent shr 8) and 0xFF; val ab = accent and 0xFF
        assertTrue("the bubble is not the accent: #%06X vs accent #%06X".format(p and 0xFFFFFF, accent and 0xFFFFFF), kotlin.math.abs(r - ar) + kotlin.math.abs(g - ag) + kotlin.math.abs(b - ab) > 120)
        // Outlaw 0.1.1 final, item 3 (Guest): the person's bubble is the pale emerald (deep emerald in dark), not a neutral tone.
        val emerald = listOf(com.jarves.mh.ui.obsidian.ObsidianFinesse.PERSON_BUBBLE_LIGHT, com.jarves.mh.ui.obsidian.ObsidianFinesse.PERSON_BUBBLE_DARK)
            .map { it.toArgb() }
        assertTrue("the bubble is the person's emerald: #%06X".format(p and 0xFFFFFF), emerald.any { e -> listOf(16, 8, 0).all { s -> kotlin.math.abs(((p shr s) and 0xFF) - ((e shr s) and 0xFF)) <= 3 } })
        val user = src("ChatScreen.kt").substringAfter("private fun UserMessage(").substringBefore("private fun AssistantMessage(")
        assertFalse("no tail on the person's bubble", user.contains("ChatBubbleShape("))
        // One message language (critic R1 M1): the agent's bubble and its typing bubble have no tail either.
        val agent = src("ChatScreen.kt").substringAfter("private fun AssistantMessage(").substringBefore("private fun MessageAction(")
        assertFalse("no tail on the agent's bubble", agent.contains("ChatBubbleShape("))
        val typing = src("ChatPolishB2.kt").substringAfter("fun TypingDots(").substringBefore("\n}\n")
        assertFalse("no tail on the typing bubble", typing.contains("ChatBubbleShape("))
    }

    @Test fun theHeaderChromeIsFlat() {
        val header = src("obsidian/ObsidianChrome.kt").substringAfter("fun ObsidianHeader(").substringBefore("private fun HeaderTitle(")
        // Design loop r11: ≡ is the one header disc (HeaderCircleButton: a solid fill and a hairline, no specular rim).
        assertTrue("the ≡ disc and the centre pill are flat", Regex("flat = !ObsidianFinesse.chromeSpecular").findAll(header).count() >= 1 && header.contains("com.jarves.mh.ui.HeaderCircleButton(menuIcon"))
        val group = src("obsidian/ObsidianChrome.kt").substringAfter("fun GlassButtonGroup(").substringBefore("private fun GroupIconButton(")
        assertFalse("the trailing capsule has no fixed top specular", group.contains("specularTop = true"))
    }
}
