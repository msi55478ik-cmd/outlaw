package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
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

/** Pure helpers of 2.2.0-beta2 (no screen). */
class ChatPolishBeta2Test {
    @Test fun paragraphDirectionFollowsTheFirstStrongCharacter_skippingCode() {
        assertTrue(ChatPolish.paragraphIsRtl("نعم. راجعتُ `CartStore.kt`", fallbackRtl = false))
        assertFalse(ChatPolish.paragraphIsRtl("Les 42 tests passent.", fallbackRtl = true))
        assertTrue("a code span is skipped", ChatPolish.paragraphIsRtl("`CartStore.kt` : راجعتُه", fallbackRtl = false))
        assertTrue("no strong character keeps the layout's", ChatPolish.paragraphIsRtl("42 · 7", fallbackRtl = true))
    }

    @Test fun twelveDpBetweenSides_fourWithinOne() {
        val p = ChatPolish.Side.PERSON
        val a = ChatPolish.Side.AGENT
        val sides = listOf(p, p, a, a, null, a)
        assertEquals(listOf(false, false, true, false, true, true), sides.indices.map { ChatPolish.extraGapAbove(sides, it) })
        assertEquals(ObsidianFinesse.agentGroupGap + ObsidianFinesse.agentSideGapExtra, 12.dp)
        assertEquals(4.dp, ObsidianFinesse.agentGroupGap)
    }

    @Test fun thePersonsAgentBubbleCarriesWhiteTextAtAA() {
        val darkAccent = Color(0xFF48AAFF) // the dark theme's accent: white on it is ~2.5:1
        val deep = ObsidianFinesse.agentUserBubbleFill(darkAccent)
        // Critic R4 N2: 4.8:1 (it was 4.55 on the dark person bubble).
        assertTrue("the bar is 4.8", ObsidianFinesse.AGENT_USER_BUBBLE_MIN_CONTRAST >= 4.8f)
        assertTrue("white on ${deep.toArgb().toUInt().toString(16)}: ${ObsidianFinesse.contrastWithWhite(deep)}", ObsidianFinesse.contrastWithWhite(deep) >= 4.8f)
        assertTrue("still a blue (b > r)", deep.blue > deep.red + 0.2f)
        val lightAccent = Color(0xFF0B66D0) // already passes: unchanged
        assertEquals(lightAccent, ObsidianFinesse.agentUserBubbleFill(lightAccent))
    }

    @Test fun onlyPlainProseHugs() {
        assertTrue(ChatPolish.bubbleCanHug("Les 42 tests passent."))
        assertTrue(ChatPolish.bubbleCanHug("1. un\n2. deux"))
        // Critic R4 S2/N1: no break inside « ./g » any more (a leading separator run stays with its word).
        assertEquals("./g r", ChatPolish.terminalWrap("./g r"))
        assertFalse(ChatPolish.bubbleCanHug("```ts\nx\n```"))
        assertFalse(ChatPolish.bubbleCanHug("| a | b |\n|---|---|"))
        assertFalse(ChatPolish.bubbleCanHug("![x](a.png)"))
    }

    // ---- Critic R4 S2 + N1: terminalWrap breaks at separators, never inside a grapheme or between Arabic letters ----

    private val zwsp = '\u200B'

    @Test fun terminalWrap_breaksAtSeparators_notMidWord() {
        assertEquals(
            "./gradlew :app:\u200BtestOnlineDebugUnitTest --tests *.\u200BChatPolishB2Test",
            ChatPolish.terminalWrap("./gradlew :app:testOnlineDebugUnitTest --tests *.ChatPolishB2Test"),
        )
        assertEquals("« --tests » stays whole", "--tests", ChatPolish.terminalWrap("--tests"))
        assertEquals("../src/\u200Bmain", ChatPolish.terminalWrap("../src/main"))
        assertEquals("a=\u200Bb", ChatPolish.terminalWrap("a=b"))
        assertEquals("a run that fits a line gets no inner break", "testOnlineDebugUnitTest", ChatPolish.terminalWrap("testOnlineDebugUnitTest", lineChars = 30))
    }

    @Test fun terminalWrap_keepsEmojiNfdAccentsAndArabicIntact() {
        val nfdE = "e\u0301"
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" // man ZWJ woman ZWJ girl
        val heart = "\u2764\uFE0F" // heart + VS16
        val command = "git commit -m \"fix 🎉 $nfdE مرحبا $family $heart 🇫🇷\""
        for (lineChars in listOf(40, 2, 1)) {
            val out = ChatPolish.terminalWrap(command, lineChars = lineChars)
            assertEquals("only zero-width spaces are added ($lineChars)", command, out.replace(zwsp.toString(), ""))
            for (piece in listOf("🎉", nfdE, "مرحبا", family, heart, "🇫🇷")) {
                assertTrue("« $piece » intact at lineChars $lineChars: ${out.map { "%04X".format(it.code) }}", out.contains(piece))
            }
        }
    }

    @Test fun terminalWrap_aTokenLongerThanALineBreaksOnlyAtGraphemes() {
        assertEquals("a\u200Bb\u200Bc\u200Bd\u200Be", ChatPolish.terminalWrap("abcde", lineChars = 3))
        // Never between two right-to-left letters, even in a run longer than a line.
        assertEquals("مرحبا", ChatPolish.terminalWrap("مرحبا", lineChars = 2))
        // The [max] cut never splits a surrogate pair.
        val out = ChatPolish.terminalWrap("🎉".repeat(400), max = 601)
        assertFalse("no lone surrogate at the end", out.last().isHighSurrogate())
        assertEquals(300, out.replace(zwsp.toString(), "").length / 2)
    }

    // ---- Critic R4 S1 / S4 / N3: the chevron in RTL, the done card's line cap, the agent hues ----

    @Test fun theOpenChevronPointsDownInBothDirections() {
        assertEquals(0f, workChevronDegrees(expanded = false, rtl = false))
        assertEquals(0f, workChevronDegrees(expanded = false, rtl = true))
        assertEquals("› turned clockwise points down", 90f, workChevronDegrees(expanded = true, rtl = false))
        assertEquals("the mirrored ‹ turns the other way to point down", -90f, workChevronDegrees(expanded = true, rtl = true))
    }

    @Test fun aDoneCollapsedCommandKeepsTwoLines_runningOrOpenTheFullCap() {
        assertEquals(2, commandMaxLines(running = false, open = false, largeText = false))
        assertEquals(2, commandMaxLines(running = false, open = false, largeText = true))
        assertEquals(runningCommandMaxLines(false), commandMaxLines(running = true, open = true, largeText = false))
        assertEquals(runningCommandMaxLines(true), commandMaxLines(running = false, open = true, largeText = true))
    }

    private fun hsvHue(c: Color): Float {
        val max = maxOf(c.red, c.green, c.blue); val min = minOf(c.red, c.green, c.blue); val d = max - min
        if (d == 0f) return 0f
        val h = when (max) { c.red -> ((c.green - c.blue) / d).mod(6f); c.green -> (c.blue - c.red) / d + 2f; else -> (c.red - c.green) / d + 4f }
        return h * 60f
    }

    @Test fun everyAgentHueCarriesWhiteAt4_8_andAmberIsNotMustard() {
        for (dark in listOf(true, false)) {
            for (hue in com.jarves.mh.outlaw.agents.AgentHue.entries) {
                val base = com.jarves.mh.ui.myagents.agentShellColour(jules.copy(tint = hue.name), dark)
                val fill = ObsidianFinesse.agentUserBubbleFill(agentColour = base, accent = Color(0xFF48AAFF))
                assertTrue("$hue (dark $dark): ${ObsidianFinesse.contrastWithWhite(fill)}", ObsidianFinesse.contrastWithWhite(fill) >= 4.8f)
            }
            val amber = ObsidianFinesse.agentUserBubbleFill(com.jarves.mh.ui.myagents.agentShellColour(jules.copy(tint = "AMBER"), dark), Color.Blue)
            // #A86800 (the old mustard) sits at 37°; the deep amber-orange #B45309 at 26°.
            assertTrue("amber leans orange, not mustard: ${hsvHue(amber)}° ${amber.toArgb().toUInt().toString(16)}", hsvHue(amber) in 18f..32f)
        }
        assertEquals("no per-agent colour: the accent", ObsidianFinesse.agentUserBubbleFill(Color(0xFF0B66D0)), ObsidianFinesse.agentUserBubbleFill(null, Color(0xFF0B66D0)))
    }

    @Test fun theDarkeningKeepsTheHue() {
        // OKLCH lightness only: the dark accent stays a vivid blue (it greyed toward #3276B1 before).
        val deep = ObsidianFinesse.agentUserBubbleFill(Color(0xFF48AAFF))
        val (_, a0, b0) = ObsidianFinesse.Oklab.of(Color(0xFF48AAFF))
        val (_, a1, b1) = ObsidianFinesse.Oklab.of(deep)
        val drift = kotlin.math.abs(kotlin.math.atan2(b1, a1) - kotlin.math.atan2(b0, a0))
        assertTrue("hue drift $drift rad", drift < 0.05f)
        assertTrue("saturated: ${deep.toArgb().toUInt().toString(16)}", deep.blue - deep.red > 0.6f)
    }

    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)

    @Test fun theBarsHairlineFadesUnlessMotionIsReduced() {
        val fade = chatHeaderEdgeSpec(reduced = false)
        assertTrue("a tween: $fade", fade is androidx.compose.animation.core.TweenSpec<*>)
        assertEquals(com.jarves.mh.ui.design.Motion.short, (fade as androidx.compose.animation.core.TweenSpec<*>).durationMillis)
        assertTrue("instant under reduced motion", chatHeaderEdgeSpec(reduced = true) is androidx.compose.animation.core.SnapSpec<*>)
    }
}

/**
 * 2.2.0-beta2 design, rendered: Guest's agent-chat bubbles (2026-10-26 09:47Z) and critic R3 N2, N3, N6 and the running
 * command. fr dark at 100 % unless a test says otherwise.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FinesseV22Beta2Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)
    private val dp get() = compose.density.density
    private var accent = Color.Unspecified
    private var page = Color.Unspecified

    private fun chat(messages: List<ChatMessage>, agent: PersonalAgent? = jules, running: Boolean = false, live: List<ActivityItem> = emptyList()) {
        compose.setContent {
            ScreenshotFrame(true) {
                accent = com.jarves.mh.ui.theme.OutlawTheme.colors.accent
                page = com.jarves.mh.ui.theme.OutlawTheme.colors.background
                CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides agent) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages,
                            isRunning = running,
                            liveProcess = live,
                            taskStartedAtMillis = if (running) System.currentTimeMillis() - 6_000 else null,
                            agentKind = AgentKind.ANTIGRAVITY,
                            projectName = "boutique",
                            composerModel = ComposerModel(label = "Gemini 3.8 Flash", effortLabel = "Élevé", mode = AgyMode.AUTO),
                            chatId = "b2d",
                            harness = HarnessState(chatId = "b2d"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(messages.size),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String): android.graphics.Bitmap {
        val file = File("build/tmp/legibility/$name.png")
        compose.onRoot().captureRoboImage(file.path, com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        return requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path)) { "no capture" }
    }

    private fun near(a: Int, b: Int, tol: Int = 3): Boolean =
        listOf(16, 8, 0).all { s -> kotlin.math.abs(((a shr s) and 0xFF) - ((b shr s) and 0xFF)) <= tol }

    private val user1 = ChatMessage(fromUser = true, text = "Salut Jules")
    private val user2 = ChatMessage(fromUser = true, text = "Tu peux relire le panier hors ligne avant ce soir ?")
    private val agent1 = ChatMessage(fromUser = false, text = "Oui, je regarde.")
    private val agent2 = ChatMessage(fromUser = false, text = "Deux points à corriger : le panier n’est pas vidé après le paiement Wave, et les quantités négatives passent encore.")
    private val user3 = ChatMessage(fromUser = true, text = "Corrige les deux.")

    @Test fun anAgentsChat_bothSidesAreBubbles_coloursAndCaps() {
        chat(listOf(user1, user2, agent1, agent2, user3))
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val users = nodes(CHAT_USER_BUBBLE_TAG).map { it.boundsInRoot }.sortedBy { it.top }
        val answers = nodes(AGENT_ANSWER_TAG).map { it.boundsInRoot }.sortedBy { it.top }
        assertEquals(3, users.size)
        assertEquals(2, answers.size)
        val listWidth = root.width - 2 * com.jarves.mh.ui.design.ChatDensity.listGutter.value * dp
        // 0.1.1 (WhatsApp density): the cap and the gutters are the chat's own tokens (were 80 % inside 16 dp).
        val cap = com.jarves.mh.ui.obsidian.ObsidianFinesse.agentBubbleMaxFraction
        (users + answers).forEach { b -> assertTrue("≤ ${cap * 100} %: ${b.width} of $listWidth", b.width <= listWidth * cap + 1f) }
        answers.forEach { b -> assertEquals("the agent on the start side", com.jarves.mh.ui.design.ChatDensity.listGutter.value * dp, b.left, 1f * dp) }
        users.forEach { b -> assertEquals("the person on the end side", root.right - com.jarves.mh.ui.design.ChatDensity.listGutter.value * dp, b.right, 1f * dp) }
        assertTrue("a short answer hugs its text", answers[0].width < answers[1].width - 40f * dp)
        val img = capture("b2d_bubbles")
        // Outlaw 0.1.2 (Guest 2026-11-01: « la bulle doit être à sa couleur »): in Jules's chat the person's bubble is
        // Jules's own blue, solid (it was the one emerald of 0.1.1 final in every chat).
        val fill = com.jarves.mh.ui.agents.AgentColors.of(jules).toArgb()
        assertEquals(0xFF1E6AE0.toInt(), fill)
        val u = users[0]
        assertTrue("the person's bubble is Jules's blue", near(img.getPixel((u.left + 6f * dp).toInt(), u.center.y.toInt()), fill))
        val a = answers[1]
        val agentPx = img.getPixel((a.left + 6f * dp).toInt(), a.center.y.toInt())
        assertFalse("the agent's bubble is a step above the page", near(agentPx, page.toArgb()))
        assertTrue("…and neutral", listOf(16, 8, 0).map { (agentPx shr it) and 0xFF }.let { it.max() - it.min() <= 6 })
    }

    /** Outlaw 0.1.2: a second agent, a second colour — Todd's green, not Jules's blue, not the emerald of the main chat. */
    @Test fun anotherAgentsChat_thePersonsBubbleIsThatAgentsColour() {
        val todd = PersonalAgent(id = "a5", name = "Todd", role = "Agenda", face = com.jarves.mh.outlaw.agents.AgentFace(com.jarves.mh.outlaw.agents.FaceShape.CLOUD, com.jarves.mh.outlaw.agents.FaceExpression.HAPPY, com.jarves.mh.outlaw.agents.AgentHue.EMERALD).encode())
        chat(listOf(user2, agent2), agent = todd)
        val img = capture("b2d_bubbles_todd")
        val u = nodes(CHAT_USER_BUBBLE_TAG).single().boundsInRoot
        val px = img.getPixel((u.left + 6f * dp).toInt(), u.center.y.toInt())
        assertTrue("Todd's green", near(px, 0xFF208248.toInt()))
        assertFalse("not Jules's blue", near(px, com.jarves.mh.ui.agents.AgentColors.of(jules).toArgb()))
    }

    @Test fun anAgentsChat_fourDpWithinASide_twelveBetweenSides() {
        chat(listOf(user1, user2, agent1, agent2, user3))
        val users = nodes(CHAT_USER_BUBBLE_TAG).map { it.boundsInRoot }.sortedBy { it.top }
        val answers = nodes(AGENT_ANSWER_TAG).map { it.boundsInRoot }.sortedBy { it.top }
        assertEquals("person → person", 4f, (users[1].top - users[0].bottom) / dp, 0.6f)
        assertEquals("agent → agent", 4f, (answers[1].top - answers[0].bottom) / dp, 0.6f)
        // 0.2.7 item 2: the answered message carries the agent's ✅ under its corner; design loop r2 (judge r1) hangs it under
        // the bubble, so its room is 22 dp (WhatsApp's reaction room).
        assertEquals("person → agent", 12f + 22f, (answers[0].top - users[1].bottom) / dp, 0.6f)
    }

    @Test fun theMainChatKeepsProseOnThePage() {
        chat(listOf(user2, agent2), agent = null)
        assertTrue("no agent bubble outside an agent's chat", nodes(AGENT_ANSWER_TAG).isEmpty())
        val img = capture("b2d_main")
        val u = nodes(CHAT_USER_BUBBLE_TAG).single().boundsInRoot
        val px = img.getPixel((u.left + 6f * dp).toInt(), u.center.y.toInt())
        // Outlaw 0.1.1 final, item 3: the main chat (and the code chat) show the same emerald bubble as the agents' chats.
        assertTrue("the main chat's bubble is the deep emerald", near(px, ObsidianFinesse.PERSON_BUBBLE_DARK.toArgb()))
    }

    private val longCommand = "./gradlew :app:testOnlineDebugUnitTest --tests *.ChatPolishB2Test"
    /** Set to true to complete the step on screen (the same card, as when the engine reports it done). */
    private val stepDone = androidx.compose.runtime.mutableStateOf(false)

    private fun runningCard(reduced: Boolean, command: String = longCommand) {
        val running = ActivityItem(title = "Bash", detail = command, kind = ActivityKind.TOOL, tool = "Bash", isComplete = false, startedAtMillis = System.currentTimeMillis() - 2_000)
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(com.jarves.mh.ui.motion.LocalReducedMotion provides reduced) {
                    val done = stepDone.value
                    val step = if (done) running.copy(isComplete = true, durationMillis = 41_300) else running
                    Box(Modifier.padding(16.dp)) { Box(Modifier.testTag("card")) { ToolCard(step, running = !done) } }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun completeStep() {
        compose.runOnIdle { stepDone.value = true }
        compose.waitForIdle()
    }

    private val indeterminate = SemanticsMatcher("indeterminate progress") { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate }

    @Test fun reducedMotion_aStillLoaderGlyph_neverAFrozenArc() {
        runningCard(reduced = true)
        assertEquals("the still glyph", 1, nodes(STILL_LOADER_TAG).size)
        assertTrue("no progress arc", compose.onAllNodes(indeterminate, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun animated_theArc_noStillGlyph() {
        runningCard(reduced = false)
        assertTrue("animated: no still glyph", nodes(STILL_LOADER_TAG).isEmpty())
        assertEquals("animated: the arc", 1, compose.onAllNodes(indeterminate, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** The command line's layout; its laid-out text is [command] (up to [shown] characters) plus zero-width spaces only. */
    private fun commandLayout(command: String = longCommand, shown: Int = command.length): TextLayoutResult {
        val node = nodes(RUNNING_COMMAND_TAG).single()
        // Critic R4 S3: TalkBack gets the raw command, whole, with no zero-width space.
        assertEquals("the whole command, never middle-cut", command, node.config[SemanticsProperties.Text].joinToString("") { it.text })
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        val layout = out.single()
        assertEquals("laid out: the command plus zero-width spaces", command.take(shown), layout.layoutInput.text.text.replace("\u200B", ""))
        return layout
    }

    @Test fun theRunningCommandShowsWhole() {
        runningCard(reduced = false)
        val layout = commandLayout()
        assertTrue("wraps over a few lines: ${layout.lineCount}", layout.lineCount in 1..6)
        assertFalse("no ellipsis for a normal command (${layout.lineCount} lines)", layout.hasVisualOverflow)
    }

    /** Only a huge command is cut, at its end. */
    @Test fun aHugeCommandEndsInAnEllipsis() {
        val huge = "./gradlew " + (1..40).joinToString(" ") { "--tests *.Class$it" }
        runningCard(reduced = false, command = huge)
        // Only the first 600 characters are laid out (four lines show at most); the cut is at the end.
        val layout = commandLayout(huge, shown = 600)
        assertEquals(runningCommandMaxLines(false), layout.lineCount)
        assertTrue("cut at the end", layout.hasVisualOverflow)
        assertTrue("the start is shown whole", layout.getLineEnd(0) > 0)
    }

    /**
     * A terminal wrap (critic R4 N1, it replaces « the first line is full »): every line ends at a space or after a
     * separator, never mid-word (« testOnlineDebu / gUnitTest »), and never with « ./ » alone.
     */
    @Test fun theCommandWrapsAtASeparator_notMidWord() {
        runningCard(reduced = false)
        val layout = commandLayout()
        assertTrue("two lines at least for this command at 360 dp: ${layout.lineCount}", layout.lineCount >= 2)
        val text = layout.layoutInput.text.text
        val lines = (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)).replace("\u200B", "") }
        for (i in 0 until lines.size - 1) {
            val end = lines[i].trimEnd(' ').last()
            assertTrue("line ${i + 1} « ${lines[i]} » ends at a break opportunity, all: $lines", lines[i].endsWith(' ') || end in "/:.=-")
        }
        assertTrue("« testOnlineDebugUnitTest » on one line: $lines", lines.any { it.contains("testOnlineDebugUnitTest") })
        assertTrue("« ./gradlew » whole: $lines", lines.first().startsWith("./gradlew"))
    }

    /** Critic R4 S3: the node TalkBack reads carries the raw command (text and description), no U+200B. */
    @Test fun talkBackReadsTheRawCommand() {
        runningCard(reduced = false)
        val node = nodes(RUNNING_COMMAND_TAG).single()
        val text = node.config[SemanticsProperties.Text].joinToString("") { it.text }
        assertEquals(longCommand, text)
        assertEquals(listOf(longCommand), node.config[SemanticsProperties.ContentDescription])
        assertFalse("no zero-width space", text.contains('\u200B'))
    }

    private fun cardHeightDp() = nodes("card").single().boundsInRoot.height / dp

    /**
     * Critic R4 S4: when the step completes the card keeps its stacked command line — same height (±1 dp), command still
     * whole — instead of jumping back to a middle-cut « ./gra…Test » beside the verb.
     */
    @Test fun aCommandCardKeepsItsHeightWhenTheStepCompletes() {
        val command = "npm install && npm run build"
        runningCard(reduced = false, command = command)
        val running = cardHeightDp()
        val runningLines = commandLayout(command).lineCount
        completeStep()
        val done = cardHeightDp()
        val layout = commandLayout(command)
        assertEquals("same line count", runningLines, layout.lineCount)
        // Whole: every character of the last line is visible (no « … »), and the layout's own height fits its box.
        val shown = layout.layoutInput.text.text
        val diag = "lines ${layout.lineCount}, size ${layout.size}, paragraph ${layout.multiParagraph.width}x${layout.multiParagraph.height}, " +
            "exceeded ${layout.multiParagraph.didExceedMaxLines}, maxLines ${layout.layoutInput.maxLines}, visible end ${layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)}/${shown.length}"
        assertEquals("done: whole, no ellipsis ($diag)", shown.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        assertFalse("done: not cut by maxLines ($diag)", layout.multiParagraph.didExceedMaxLines)
        assertTrue("running $running dp vs done $done dp", kotlin.math.abs(running - done) <= 1f)
    }

    @Test fun aCommandCardKeepsItsHeightWhenTheStepCompletes_longCommand() {
        runningCard(reduced = false)
        val running = cardHeightDp()
        val lines = commandLayout().lineCount
        completeStep()
        val layout = commandLayout()
        assertEquals("done collapsed: the command up to its two-line cap", minOf(lines, DONE_COMMAND_MAX_LINES), layout.lineCount)
        if (lines <= DONE_COMMAND_MAX_LINES) {
            assertTrue("running $running dp vs done ${cardHeightDp()} dp", kotlin.math.abs(running - cardHeightDp()) <= 1f)
            assertFalse(layout.hasVisualOverflow)
        } else {
            // The first two lines stay exactly as they were while running (whole up to the cap, ellipsis after).
            assertTrue("cut at the end only", layout.hasVisualOverflow)
            assertTrue("starts whole", layout.layoutInput.text.text.replace("\u200B", "").startsWith("./gradlew :app:"))
        }
    }

    /** Outlaw 0.1.1 final, item 6: the live work is ONE line while it runs; a tap opens it. */
    private fun openLiveRow() {
        compose.onAllNodes(androidx.compose.ui.test.hasText("Exécute", substring = true) and androidx.compose.ui.test.hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
    }

    private val runningStep = ActivityItem(title = "Bash", detail = longCommand, kind = ActivityKind.TOOL, tool = "Bash", isComplete = false, startedAtMillis = System.currentTimeMillis() - 2_000)

    /** Design loop r1 (Guest Nov 9 « pas de mécanismes »): the main chat's live work is ONE quiet line — no « Travaille »
     *  header, no « Exécute » card under it. (Replaces critic R4 N4's open live row, which no chat shows any more.) */
    @Test fun theOpenLiveRowSaysTheVerbOnce() {
        chat(listOf(ChatMessage(fromUser = true, text = "Lance les tests.")), agent = null, running = true, live = listOf(runningStep))
        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text } }
        assertEquals("one quiet line", 1, nodes(V027_QUIET_LINE_TAG).size)
        assertEquals("no « Exécute » card: $texts", 0, texts.count { it.startsWith("Exécute") })
    }

    /** Design loop r1: with nothing done yet the quiet line has nothing to open — no chevron (replaces critic R4 S1). */
    @Test fun theOpenChevronPointsDown() {
        chat(listOf(ChatMessage(fromUser = true, text = "Lance les tests.")), agent = null, running = true, live = listOf(runningStep))
        assertEquals("one quiet line", 1, nodes(V027_QUIET_LINE_TAG).size)
        assertTrue("no work chevron", nodes("v22-work-chevron").isEmpty())
    }

    /** Critic R4 N5: the typing dots' bubble is as tall as a one-line answer bubble (±2 dp). */
    @Test fun theTypingBubbleIsAsTallAsAOneLineAnswer() {
        chat(listOf(ChatMessage(fromUser = true, text = "Salut"), ChatMessage(fromUser = false, text = "Oui.")), running = true)
        val typing = nodes(AGENT_TYPING_BUBBLE_TAG).single().boundsInRoot.height / dp
        val bubble = nodes(AGENT_ANSWER_TAG).single().boundsInRoot
        // 0.2.7 (Guest): an agent's bubble no longer carries its hour, so the dots match the whole bubble.
        assertTrue("no hour in the agent's bubble", nodes(BUBBLE_TIME_TAG).isEmpty())
        val answer = bubble.height / dp
        assertTrue("typing $typing dp vs one-line answer $answer dp", kotlin.math.abs(typing - answer) <= 2f)
    }

    @Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
    @Test fun theRunningCommandShowsWhole_at150Percent() = theRunningCommandShowsWhole()

    @Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
    @Test fun theRunningCommandShowsWhole_inArabic() = theRunningCommandShowsWhole()

    @Test fun orderedListMarkersShareOneColumn() {
        compose.setContent {
            ScreenshotFrame(true) { MarkdownText("1. Le panier n’est pas vidé.\n2. Les quantités négatives passent.\n10. Dix.", Modifier.padding(16.dp)) }
        }
        compose.waitForIdle()
        val markers = nodes(NUMBER_MARKER_TAG).map { it.boundsInRoot }
        assertEquals(3, markers.size)
        assertTrue("one width: ${markers.map { it.width }}", markers.all { kotlin.math.abs(it.width - markers[0].width) < 0.5f })
        assertTrue("one start: ${markers.map { it.left }}", markers.all { kotlin.math.abs(it.left - markers[0].left) < 0.5f })
    }

    private fun headerGap(): Float {
        compose.setContent {
            ScreenshotFrame(true) {
                Column {
                    AgentChatHeader(jules, running = false, verb = ChatPolish.Verb.CHECKS, onBack = {}, backLabel = "Retour", onName = {}, modifier = Modifier.testTag("hdr"))
                }
            }
        }
        compose.waitForIdle()
        val header = nodes("hdr").single().boundsInRoot
        // 2.2 dots (Guest 2026-10-26 09:55Z): the name now sits in a pill under the mascot; the 12 dp run from the pill (the
        // name element as seen) down to the hairline.
        // Outlaw 0.1.1 final, item 5: the status line (« en ligne ») now always sits under the name; the 12 dp run from it.
        // Outlaw 0.1.3 (Dot): no status line at rest — the name sits in a white label under the mascot; the 12 dp run from it.
        val name = nodes(AGENT_HEADER_LABEL_TAG).single().boundsInRoot
        return (header.bottom - name.bottom) / dp
    }

    /** Critic R3 N3: 12 dp from the agent's name down to the bar's edge (the hairline), at 100 % and 150 %. */
    @Test fun theAgentNameSits12dpAboveTheHairline() {
        val gap = headerGap()
        // 12 dp of bar padding plus the name button's own 2 dp (its pressed highlight); it was 4 + 2.
        assertTrue("name to hairline: $gap dp", gap >= 12f - 0.6f && gap <= 14f + 0.6f)
    }

    @Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
    @Test fun theAgentNameSits12dpAboveTheHairline_at150Percent() = theAgentNameSits12dpAboveTheHairline()
}

/** Critic R3 N1, rendered in RTL: each answer's action row sits on its paragraph's side. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class FinesseV22Beta2RtlTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)
    private val dp get() = compose.density.density
    private val inset get() = ObsidianFinesse.messageActionInset.value * dp

    private fun chat(answer: String, agent: PersonalAgent?) {
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides agent) {
                    ChatTab(
                        state = ChatTabState(
                            messages = listOf(ChatMessage(fromUser = true, text = "هل يمكنك مراجعة السلة؟"), ChatMessage(fromUser = false, text = answer)),
                            agentKind = AgentKind.ANTIGRAVITY,
                            projectName = "boutique",
                            composerModel = ComposerModel(label = "Gemini 3.8 Flash", effortLabel = "عالٍ", mode = AgyMode.AUTO),
                            chatId = "b2r",
                            harness = HarnessState(chatId = "b2r"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(2),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String): android.graphics.Bitmap {
        val file = File("build/tmp/legibility/$name.png")
        compose.onRoot().captureRoboImage(file.path, com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        return requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path)) { "no capture for $name" }
    }

    /** Critic R4 S1: in RTL the open trace's chevron points down too (the mirrored ‹ turned the other way; it pointed up). */
    @Test fun theOpenChevronPointsDown_inRtl() {
        compose.setContent {
            ScreenshotFrame(true) {
                ChatTab(
                    state = ChatTabState(
                        messages = listOf(ChatMessage(fromUser = true, text = "شغّل الاختبارات.")),
                        isRunning = true,
                        liveProcess = listOf(ActivityItem(title = "Bash", detail = "./gradlew test", kind = ActivityKind.TOOL, tool = "Bash", isComplete = false, startedAtMillis = System.currentTimeMillis() - 2_000)),
                        taskStartedAtMillis = System.currentTimeMillis() - 6_000,
                        agentKind = AgentKind.ANTIGRAVITY,
                        projectName = "boutique",
                        composerModel = ComposerModel(label = "Gemini 3.8 Flash", effortLabel = "عالٍ", mode = AgyMode.AUTO),
                        chatId = "b2r",
                        harness = HarnessState(chatId = "b2r"),
                    ),
                    actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                    listState = rememberChatEndListState(1),
                )
            }
        }
        compose.waitForIdle()
        // Design loop r1 (Guest Nov 9 « pas de mécanismes »): the live work is ONE quiet line in RTL too, nothing to open
        // while the first step runs (the chevron's direction stays pinned by theOpenChevronPointsDownInBothDirections).
        assertEquals("one quiet line", 1, nodes(V027_QUIET_LINE_TAG).size)
        assertTrue("no work chevron", nodes(WORK_DISCLOSURE_CHEVRON_TAG).isEmpty())
    }

    private val arabic = "نعم، راجعتُ السلة وهناك نقطتان يجب إصلاحهما."
    private val french = "Les 42 tests passent."

    /** Unclipped bounds: the action rows reach 16 dp past the list's content edge (their 48 dp targets). */
    private fun bounds(tag: String): androidx.compose.ui.geometry.Rect = nodes(tag).single().let {
        androidx.compose.ui.geometry.Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
    }

    private fun agentRowUnderBubble(text: String) {
        chat(text, jules)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val bubble = bounds(AGENT_ANSWER_TAG)
        assertEquals("$text: the agent's bubble on the RTL start (right)", root.right - com.jarves.mh.ui.design.ChatDensity.listGutter.value * dp, bubble.right, 1f * dp)
        // Outlaw 0.1.1 final (items 1 + 4): no action row under the bubble; its hour sits inside it.
        assertTrue("$text: no icons under the bubble", nodes(ASSISTANT_ACTIONS_TAG).isEmpty())
        // 0.2.7 (Guest, Nov 9): no hour in an agent's bubble any more (long-press shows it).
        assertTrue("$text: no hour in the agent's bubble", nodes(BUBBLE_TIME_TAG).isEmpty())
    }

    @Test fun anAgentsChat_arabicAnswer_theRowSitsUnderTheBubble_onTheRight() = agentRowUnderBubble(arabic)

    @Test fun anAgentsChat_frenchAnswer_theRowStillSitsUnderTheBubble() = agentRowUnderBubble(french)

    @Test fun theMainChat_arabicProse_theRowOnTheRight() {
        chat(arabic, null)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val row = bounds(ASSISTANT_META_TAG)
        assertEquals("Arabic prose starts on the right: so does its hour row", root.right - com.jarves.mh.ui.design.ChatDensity.listGutter.value * dp, row.right, 1f * dp)
    }

    @Test fun theMainChat_frenchProse_theRowOnTheLeft() {
        chat(french, null)
        val row = bounds(ASSISTANT_META_TAG)
        assertEquals("French prose in the Arabic UI starts on the left: so does its hour row", com.jarves.mh.ui.design.ChatDensity.listGutter.value * dp, row.left, 1f * dp)
    }
}

/**
 * Critic R4 S1: does the work disclosure's chevron point down? An ink centroid cannot tell « v » from « ^ » (both arms
 * span the same rows), so this compares the ink's width in the top quarter of its rows with the bottom quarter: wide at
 * the top and narrow at the apex is « v ».
 */
internal fun chevronPointsDown(compose: androidx.compose.ui.test.junit4.ComposeContentTestRule, img: android.graphics.Bitmap): Boolean {
    val node = compose.onAllNodes(hasTestTag(WORK_DISCLOSURE_CHEVRON_TAG), useUnmergedTree = true).fetchSemanticsNodes().single()
    val b = node.boundsInRoot
    val x0 = b.left.toInt().coerceAtLeast(0); val x1 = b.right.toInt().coerceAtMost(img.width - 1)
    val y0 = b.top.toInt().coerceAtLeast(0); val y1 = b.bottom.toInt().coerceAtMost(img.height - 1)
    fun lum(p: Int) = (0.2126f * android.graphics.Color.red(p) + 0.7152f * android.graphics.Color.green(p) + 0.0722f * android.graphics.Color.blue(p)) / 255f
    val bg = lum(img.getPixel(x0, y0))
    val inkRows = (y0..y1).associateWith { y -> (x0..x1).filter { x -> kotlin.math.abs(lum(img.getPixel(x, y)) - bg) > 0.12f } }.filterValues { it.isNotEmpty() }
    require(inkRows.size >= 4) { "no chevron ink in $b" }
    val top = inkRows.keys.min(); val bottom = inkRows.keys.max(); val q = ((bottom - top) / 4).coerceAtLeast(1)
    fun span(rows: IntRange) = rows.mapNotNull { inkRows[it] }.maxOfOrNull { it.max() - it.min() + 1 } ?: 0
    val topWidth = span(top..top + q); val bottomWidth = span(bottom - q..bottom)
    return topWidth > bottomWidth + 2
}
