package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.testTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.obsidian.ObsidianFinesse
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
 * 2.2 « plus pro », round 3 (critic R2 S1, S2, N1, N2, N6; Guest 2026-10-25 22:49Z « Opaque » is in [Beta3UiTest]):
 * the person's bubble keeps a start gutter, the Fil shows one live indicator, the message actions line up with the
 * message's edge, the iMessage tail code is gone and the live tool card is neutral.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FinesseV22ProR3Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun src(path: String) = File(main, "java/com/jarves/mh/ui/$path").readText()
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)

    private fun chat(messages: List<ChatMessage>, running: Boolean = false, live: List<ActivityItem> = emptyList(), agent: PersonalAgent? = jules) {
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides agent) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages,
                            isRunning = running,
                            liveProcess = live,
                            taskStartedAtMillis = if (running) System.currentTimeMillis() - 6_000 else null,
                            agentKind = AgentKind.ANTIGRAVITY,
                            projectName = "boutique",
                            composerModel = ComposerModel(
                                label = "Gemini 3.8 Flash",
                                effortLabel = androidx.compose.ui.res.stringResource(R.string.chat_effort_high),
                                mode = AgyMode.AUTO,
                            ),
                            chatId = "r3",
                            harness = HarnessState(chatId = "r3"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(messages.size),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private val question = ChatMessage(fromUser = true, text = "Tu peux relire le panier hors ligne avant ce soir et me dire ce qui bloque encore le paiement Wave ?")

    // The main chat's rule (2.2.0-beta2: an agent's chat caps both sides, FinesseV22Beta2Test). 0.1.1 (WhatsApp density):
    // the bubble keeps its start gutter inside the chat's gutters, never wider than what is left (was 80 % of the screen).
    @Test fun thePersonsBubbleKeepsAStartGutter_atMost80PercentOfTheScreen() {
        chat(listOf(question), agent = null)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bubble = nodes(CHAT_USER_BUBBLE_TAG).single().boundsInRoot
        val density = compose.density.density
        val room = root.width - (ObsidianFinesse.userBubbleStartGutter.value + 2 * com.jarves.mh.ui.design.ChatDensity.listGutter.value) * density
        assertTrue("bubble ${bubble.width} px of a ${root.width} px screen (room $room)", bubble.width <= room + 1f && bubble.width <= root.width * 0.87f)
        assertTrue("the start-side gutter: left ${bubble.left / density} dp", bubble.left >= ObsidianFinesse.userBubbleStartGutter.value * density - 1f)
    }

    @Test fun theNextMessageSitsCloseUnderThePersonsActionRow() {
        chat(listOf(question, ChatMessage(fromUser = false, text = "Le panier se vide maintenant après le paiement Wave.")))
        val bubble = nodes(CHAT_USER_BUBBLE_TAG).single().boundsInRoot
        val answer = nodes(AGENT_ANSWER_TAG).single().boundsInRoot
        val gapDp = (answer.top - bubble.bottom) / compose.density.density
        // The 48 dp row tucks 10 dp into the gap above and gives 10 dp back below (critic R3 S1; it was 48 + 16 = 64 dp).
        assertTrue("bubble bottom to the next message: $gapDp dp", gapDp <= 48f + 8f)
    }

    @Test fun oneLiveIndicator_theWorkRowAloneOnceAStepShows() {
        val step = ActivityItem(title = "Bash", detail = "./gradlew test", kind = ActivityKind.TOOL, tool = "Bash", isComplete = false, startedAtMillis = System.currentTimeMillis() - 2_000)
        chat(listOf(question), running = true, live = listOf(step))
        assertTrue("no typing dots once LiveWork shows a step", nodes(CHAT_TYPING_ROW_TAG).isEmpty())
        // 0.2.2 item 1b (Grok Bot) → 0.2.7 polish → design loop r15 (GUEST DECISION Nov 11, « 1 »): in an agent chat the
        // status is the header's label alone — no work line in the thread.
        assertEquals("the header is the one indicator", 0, nodes(V027_QUIET_LINE_TAG).size)
        assertTrue("no capsule, no step list open by default", nodes(V027_LIVE_STEPS_TAG).isEmpty() && nodes(OBSIDIAN_CAPSULE_TAG).isEmpty())
        // No command on the agent side, ever.
        val commandTexts = compose.onAllNodes(androidx.compose.ui.test.hasText("./gradlew test", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("no command shown: ${commandTexts.size}", commandTexts.isEmpty())
    }

    @Test fun oneLiveIndicator_theDotsAloneBeforeAnything() {
        chat(listOf(question), running = true)
        assertEquals(1, nodes(CHAT_TYPING_ROW_TAG).size)
        assertTrue("no second (work-row) indicator under the dots", nodes(OBSIDIAN_CAPSULE_TAG).isEmpty())
        assertEquals("one indicator: the dots or the live line, never both", 1, nodes(CHAT_TYPING_ROW_TAG).size + nodes(V027_QUIET_LINE_TAG).size)
    }

    private val answerText = "Le panier se vide maintenant après le paiement Wave."

    /** The ink in a horizontal band (y0..y1 px, x0..x1 px) that differs from the page: its pixel count. */
    private fun inkPixels(img: android.graphics.Bitmap, page: Int, x0: Int, x1: Int, y0: Int, y1: Int): Int {
        var n = 0
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(img.height)) for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(img.width)) {
            if (!near(img.getPixel(x, y), page, 24)) n++
        }
        return n
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun noActionRow(name: String, agent: PersonalAgent?) {
        var page = 0
        compose.setContent {
            ScreenshotFrame(true) {
                page = com.jarves.mh.ui.theme.OutlawTheme.colors.background.toArgb()
                CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides agent) {
                    ChatTab(
                        state = ChatTabState(
                            messages = listOf(question, ChatMessage(fromUser = false, text = answerText)),
                            agentKind = AgentKind.ANTIGRAVITY,
                            projectName = "boutique",
                            composerModel = ComposerModel(label = "Gemini 3.8 Flash", effortLabel = "Élevé", mode = AgyMode.AUTO),
                            chatId = "r3l",
                            harness = HarnessState(chatId = "r3l"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(2),
                    )
                }
            }
        }
        compose.waitForIdle()
        val d = compose.density.density
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bubble = nodes(CHAT_USER_BUBBLE_TAG).single().boundsInRoot
        val answer = if (agent != null) nodes(AGENT_ANSWER_TAG).single().boundsInRoot
        else compose.onAllNodes(androidx.compose.ui.test.hasText(answerText, substring = true), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        val file = File("build/tmp/legibility/$name.png")
        compose.onRoot().captureRoboImage(file.path, com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        val img = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path)) { "no capture" }
        assertTrue("$name: no action row is composed under the answer", nodes(ASSISTANT_ACTIONS_TAG).isEmpty())
        val composerTop = nodes(OBSIDIAN_COMPOSER_TAG).firstOrNull()?.boundsInRoot?.top ?: root.bottom
        // The person's side: the band right under the bubble (where Copier / Modifier sat), up to the answer.
        val userBottom = minOf(bubble.bottom + 26 * d, answer.top - 1, composerTop - 1)
        // 0.2.7 item 2: the agent's status reaction (✅) hangs on the bubble's bottom-start corner — a reaction, not an action
        // icon; the band is checked to its end side.
        val badgeRight = nodes(REACTION_BADGE_TAG).map { it.boundsInRoot }.filter { it.top <= bubble.bottom + 2 * d }.maxOfOrNull { it.right }
        val userLeft = maxOf(bubble.left, (badgeRight ?: bubble.left) + 2 * d)
        assertEquals("$name: no glyph under the person's bubble", 0, inkPixels(img, page, userLeft.toInt(), root.right.toInt(), (bubble.bottom + 2 * d).toInt(), userBottom.toInt()))
        // The answer's side: under the answer (where Copier / Réessayer / Lire sat), up to the composer.
        // In the main chat the prose answer's hour (« 09:41 ») sits right under it, WhatsApp-style: the band starts below it.
        val hourBottom = nodes(BUBBLE_TIME_TAG).map { it.boundsInRoot }.filter { it.top >= answer.bottom - d && it.top <= answer.bottom + 30 * d }.maxOfOrNull { it.bottom }
        val answerTop = maxOf(answer.bottom + 6 * d, (hourBottom ?: 0f) + 2 * d)
        val answerBottom = minOf(answerTop + 36 * d, composerTop - 1)
        assertEquals("$name: no glyph under the answer", 0, inkPixels(img, page, 0, root.right.toInt(), answerTop.toInt(), answerBottom.toInt()))
    }

    /**
     * Outlaw 0.1.1 final, item 4 (2.2.0-beta2 critic R3 N7 measured the action glyphs' alignment here): the messages carry
     * no icons any more — Copier, Répondre, Modifier, Réessayer live in the long-press menu. Measured on the rendered pixels,
     * not read from the source: nothing is drawn under the person's bubble nor under the answer (its bubble in an agent's chat).
     */
    @Test fun noIconsUnderTheMessages() = noActionRow("r3_no_actions_agent", jules)

    /** The same in the main chat, where the answer is prose on the page. */
    @Test fun noIconsUnderTheMessages_mainChat() = noActionRow("r3_no_actions_main", null)

    @Test fun theIMessageTailCodeIsGone() {
        val gone = runCatching { Class.forName("com.jarves.mh.ui.ChatBubbleShape") }.isFailure
        assertTrue("ChatBubbleShape is deleted", gone)
        val names = ChatPolish::class.java.declaredMethods.map { it.name }
        assertFalse("no userTail / agentTail: $names", names.any { it == "userTail" || it == "agentTail" })
        assertFalse("the typing row has no unreachable label branch", src("ChatPolishB2.kt").substringAfter("fun ChatTypingRow(").substringBefore("\n}\n").contains("b2chat_status"))
    }

    private fun rgb(p: Int) = Triple((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
    private fun near(a: Int, b: Int, tol: Int = 2): Boolean {
        val (ar, ag, ab) = rgb(a); val (br, bg, bb) = rgb(b)
        return kotlin.math.abs(ar - br) <= tol && kotlin.math.abs(ag - bg) <= tol && kotlin.math.abs(ab - bb) <= tol
    }

    /** Guest « Opaque » (2026-10-25 22:49Z): renders the real chat and reads the bar's pixels. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun topBar(name: String, expectHairline: Boolean) {
        var page = 0
        var hair = 0
        compose.setContent {
            ScreenshotFrame(true) {
                val c = com.jarves.mh.ui.theme.OutlawTheme.colors
                page = c.background.toArgb()
                hair = c.border.compositeOver(c.background).toArgb()
                // 0.1.1: steps now fold into one-line pills and read images are no longer drawn, so the sample turn fits one
                // screen even at 150 %; the scrolled case doubles it so the Fil really runs under the bar.
                val base = workspaceState().copy(themeMode = com.jarves.mh.ui.theme.AppThemeMode.DARK)
                WorkspaceScreen(state = if (expectHairline) base.withChat { copy(messages = messages + messages.map { it.copy(id = it.id + "-again") }) } else base)
            }
        }
        compose.waitForIdle()
        val bar = nodes(CHAT_HEADER_TAG).first().boundsInRoot
        val pill = nodes(com.jarves.mh.ui.obsidian.PROJECT_PILL_TAG).first().boundsInRoot
        val density = compose.density.density
        val file = File("build/tmp/legibility/$name.png")
        compose.onRoot().captureRoboImage(file.path, com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        val img = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path)) { "no capture" }
        // Between the ≡ target (10 + 48 dp) and the centre pill: nothing but the page colour, from the top of the screen
        // to just above the bar's bottom edge — no list text shows through.
        val menuEnd = 58f * density
        assertTrue("a gap between ≡ and the pill: ${pill.left}", pill.left > menuEnd + 2f)
        val x = ((menuEnd + pill.left) / 2f).toInt()
        val bottom = bar.bottom.toInt() - 1
        for (y in 0 until bottom - 1) {
            val p = img.getPixel(x, y)
            assertTrue("bar pixel ($x,$y) #%06X is not the page #%06X".format(p and 0xFFFFFF, page and 0xFFFFFF), near(p, page))
        }
        val edge = img.getPixel(x, bottom)
        if (expectHairline) assertTrue("scrolled: the hairline #%06X at the bar's bottom, expected #%06X".format(edge and 0xFFFFFF, hair and 0xFFFFFF), near(edge, hair))
        else assertTrue("at rest: no hairline (#%06X)".format(edge and 0xFFFFFF), near(edge, page))
    }

    @Test fun theTopBarIsOpaque_noHairlineAtRest() = topBar("r3_bar_rest", expectHairline = false)

    /** At 150 % text the chat is scrolled under the bar (fin_fr_dark_font150_chat): opaque band + the hairline. */
    @Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
    @Test fun theTopBarIsOpaque_hairlineWhenScrolled() = topBar("r3_bar_scrolled", expectHairline = true)

    /**
     * 2.2.0-beta2 (critic R3 N7): a pixel probe instead of a source read. The running card (glyph, verb, command, time,
     * spinner) and the spinner the verify row uses are drawn in neutral inks only: no pixel inside them carries colour
     * (max − min channel ≤ 28 on a 0–255 scale; the dark accent #48AAFF is 183), and something was drawn.
     */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test fun theLiveToolCardIsNeutral() {
        val step = ActivityItem(title = "Bash", detail = "./gradlew test", kind = ActivityKind.TOOL, tool = "Bash", isComplete = false, startedAtMillis = System.currentTimeMillis() - 2_000)
        var page = 0
        compose.setContent {
            ScreenshotFrame(true) {
                page = com.jarves.mh.ui.theme.OutlawTheme.colors.background.toArgb()
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp)) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.testTag("probe-card")) { ToolCard(step, running = true) }
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(top = 16.dp).testTag("probe-spinner")) { RunningSpinner(16.dp) }
                }
            }
        }
        compose.waitForIdle()
        val file = File("build/tmp/legibility/r3_tool_card_probe.png")
        compose.onRoot().captureRoboImage(file.path, com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        val img = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path)) { "no capture" }
        for (tag in listOf("probe-card", "probe-spinner")) {
            val b = nodes(tag).single().boundsInRoot
            var drawn = 0
            var coloured = 0
            for (y in b.top.toInt() until b.bottom.toInt().coerceAtMost(img.height)) for (x in b.left.toInt() until b.right.toInt().coerceAtMost(img.width)) {
                val (r, g, bl) = rgb(img.getPixel(x, y))
                if (maxOf(r, g, bl) - minOf(r, g, bl) > 28) coloured++
                if (!near(img.getPixel(x, y), page, 6)) drawn++
            }
            assertEquals("$tag: coloured pixels", 0, coloured)
            assertTrue("$tag: something was drawn ($drawn px)", drawn > 20)
        }
    }
}
