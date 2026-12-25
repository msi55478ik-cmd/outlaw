package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.motion.Beta2Motion
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** 2.0.0-beta2 chat polish: the pure rules (verbs, the new-messages count, the dots' wave; 2.2: one live indicator). */
class ChatPolishB2Test {

    // 2.2 « pro » (critic R2 N2): the iMessage tails (userTail / agentTail, ChatBubbleShape) are deleted with their rules.

    @Test fun oneLiveIndicator_dotsAloneUntilAStepOrAThought_thenTheWorkRowAlone() {
        val i = ChatPolish::liveIndicator
        assertEquals(ChatPolish.LiveIndicator.TYPING, i(true, true, 0, false))
        assertEquals("a step started: the work row only", ChatPolish.LiveIndicator.WORK, i(true, true, 1, false))
        assertEquals("thinking: the work row only", ChatPolish.LiveIndicator.WORK, i(true, true, 0, true))
        assertEquals("the answer is being written: the work row only", ChatPolish.LiveIndicator.WORK, i(true, false, 0, false))
        assertEquals("a finished turn keeps its work row, no dots", ChatPolish.LiveIndicator.WORK, i(false, true, 3, false))
        assertEquals(ChatPolish.LiveIndicator.NONE, i(false, true, 0, false))
    }

    @Test fun verbs() {
        fun tool(t: String, d: String = "") = ActivityItem(title = t, detail = d, kind = ActivityKind.TOOL, tool = t, isComplete = false)
        assertEquals(ChatPolish.Verb.THINKS, ChatPolish.verbOf(null, false))
        assertEquals(ChatPolish.Verb.THINKS, ChatPolish.verbOf(tool("Bash", "ls"), true))
        assertEquals(ChatPolish.Verb.CHECKS, ChatPolish.verbOf(tool("Bash", "./gradlew test"), false))
        assertEquals(ChatPolish.Verb.RUNS, ChatPolish.verbOf(tool("Bash", "ls -la"), false))
        assertEquals(ChatPolish.Verb.READS, ChatPolish.verbOf(tool("Read", "a.kt"), false))
        assertEquals(ChatPolish.Verb.WRITES, ChatPolish.verbOf(tool("Edit", "a.kt"), false))
        assertEquals(ChatPolish.Verb.SEARCHES, ChatPolish.verbOf(tool("Grep", "TODO"), false))
        assertEquals(ChatPolish.Verb.WORKS, ChatPolish.verbOf(tool("Mystery"), false))
    }

    @Test fun newMessagesCount() {
        assertEquals(0, ChatPolish.newSince(null, 9))
        assertEquals(0, ChatPolish.newSince(9, 9))
        assertEquals(3, ChatPolish.newSince(6, 9))
        assertEquals(0, ChatPolish.newSince(9, 4))
    }

    @Test fun typingWaveLightsOneDotAtATime() {
        for (i in 0..2) {
            val peak = (i + 0.5f) / 3f
            assertEquals(1f, Beta2Motion.typingDotAlpha(peak, i), 0.01f)
            assertEquals(0.35f, Beta2Motion.typingDotAlpha(peak, (i + 1) % 3), 0.01f)
        }
    }
}

/** Review shots v2b2_<light|dark>_chat_polish / _chat_typing (never goldens: review only). */
abstract class V2b2ChatShots(private val theme: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "v2b2_${theme}_$name"
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)

    @Composable
    private fun Chat(
        messages: List<ChatMessage>,
        running: Boolean = false,
        live: List<ActivityItem> = emptyList(),
        listState: androidx.compose.foundation.lazy.LazyListState = rememberChatEndListState(messages.size),
    ) {
        CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides jules) {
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
                    chatId = "b2c",
                    harness = HarnessState(chatId = "b2c"),
                ),
                actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                listState = listState,
            )
        }
    }

    // 2.2.0-beta2 (critic R3 N1): the Arabic shots carry real Arabic prose (code stays Latin); one answer in the agent
    // chat stays French on purpose (a mixed thread: its paragraph runs LTR inside the bubble on the RTL side).
    private val thread get() = listOf(
        ChatMessage(fromUser = true, text = tr("Salut Jules", "Hi Jules", "مرحبًا Jules")),
        ChatMessage(fromUser = true, text = tr("Tu peux relire le panier hors ligne avant ce soir ?", "Can you review the offline cart before tonight?", "هل يمكنك مراجعة السلة دون اتصال قبل هذا المساء؟")),
        ChatMessage(fromUser = false, text = tr(
            "Oui. J’ai relu `CartStore.kt` : deux points à corriger.\n\n1. Le panier n’est pas vidé après le paiement Wave.\n2. Les quantités négatives passent encore.",
            "Yes. I read `CartStore.kt`: two things to fix.\n\n1. The cart is not emptied after the Wave payment.\n2. Negative quantities still go through.",
            "نعم. راجعتُ `CartStore.kt`: هناك نقطتان يجب إصلاحهما.\n\n1. لا تُفرَّغ السلة بعد الدفع عبر Wave.\n2. ما زالت الكميات السالبة مقبولة.",
        )),
        ChatMessage(fromUser = true, text = tr("Corrige les deux et lance les tests.", "Fix both and run the tests.", "أصلح النقطتين وشغّل الاختبارات.")),
    )

    @Test fun chatPolish() = shot(n("chat_polish"), dark) { Chat(thread) }

    /** The agent chat as Guest's refs (10:23Z): header like a Messages contact (header composed above the Fil); 2.2: prose on the page, idle header (critic R2 N5). */
    @Test fun agentChat() = shot(n("agent_chat"), dark) {
        val messages = thread + ChatMessage(fromUser = false, text = tr(
            "C’est corrigé : le panier se vide après le paiement Wave et les quantités négatives sont refusées.",
            "Fixed: the cart empties after the Wave payment and negative quantities are refused.",
            "تمّ الإصلاح: تُفرَّغ السلة بعد الدفع عبر Wave وتُرفض الكميات السالبة.",
        )) +
            // The mixed case, on purpose: a French line in the Arabic UI (it stays French in every locale).
            ChatMessage(fromUser = false, text = "Les 42 tests passent.")
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides jules) { com.jarves.mh.ui.agentChatShot {
            androidx.compose.foundation.layout.Column {
                // 0.1.3 (refs Espresso / Puck): the agent header as WorkspaceScreen draws it — the chat's background, no
                // hairline, the Fil fading out under it.
                val c = com.jarves.mh.ui.theme.OutlawTheme.colors
                AgentChatHeader(
                    jules, running = false, verb = ChatPolish.Verb.CHECKS, onBack = {}, backLabel = "Retour", onName = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                )
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) {
                    Chat(messages, listState = list)
                }
            }
        }}
    }

    /** beta2 gauntlet design M4: a 40-character agent name ends in « … » between the ‹ and call buttons. */
    // A golden (fr light/dark, GOLDEN_SHOTS), not only a review shot: the clearance must not regress.
    @Test fun agentHeaderLongName() = shot("fr_${theme}_v2b2_agent_header_long_name", dark) {
        androidx.compose.foundation.layout.Column {
            AgentChatHeader(
                jules.copy(name = "Assistante administrative et comptables"),
                running = true,
                verb = ChatPolish.Verb.CHECKS,
                onBack = {},
                backLabel = "Retour",
                onName = {},
            )
        }
    }

    // 2.2.0-beta2: a real-length command, shown whole on the running card (it was middle-cut « ./gra…ew test »).
    private val runningStep get() = ActivityItem(
        title = "Bash", detail = "./gradlew :app:testOnlineDebugUnitTest --tests *.ChatPolishB2Test", kind = ActivityKind.TOOL, tool = "Bash",
        isComplete = false, startedAtMillis = System.currentTimeMillis() - 2_000,
    )

    @Test fun chatTyping() = shot(n("chat_typing"), dark, settleSpinner = true) {
        Chat(thread, running = true, live = listOf(runningStep))
    }

    /** Critic R4 S4: the same step once done — the card keeps the stacked command line (no jump, no middle cut). */
    @Test fun chatTypingDone() = shot(n("chat_typing_done"), dark) {
        Chat(thread, running = false, live = listOf(runningStep.copy(isComplete = true, durationMillis = 41_300)))
    }

    /** Critic R4 N5: the typing dots in the agent's bubble, as tall as a one-line answer. */
    @Test fun agentChatTypingDots() = shot(n("agent_chat_typing_dots"), dark) {
        Chat(thread, running = true)
    }

    /**
     * Critic R4 N3: the person's bubble in each of the 8 agent hues (white text, the AA darkening applied), so the
     * tints are looked at, not only computed. One row per hue with its hex and contrast.
     */
    @Test fun agentHueStrip() = shot(n("agent_hue_strip"), dark) {
        val c = com.jarves.mh.ui.theme.OutlawTheme.colors
        androidx.compose.foundation.layout.Column(
            androidx.compose.ui.Modifier.padding(16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        ) {
            (listOf<Pair<String, androidx.compose.ui.graphics.Color?>>("ACCENT" to null) + com.jarves.mh.outlaw.agents.AgentHue.entries.map { h ->
                h.name to com.jarves.mh.ui.myagents.agentShellColour(jules.copy(tint = h.name), dark)
            }).forEach { (name, base) ->
                val fill = com.jarves.mh.ui.obsidian.ObsidianFinesse.agentUserBubbleFill(agentColour = base, accent = c.accent)
                val hex = "#%06X".format(fill.toArgb() and 0xFFFFFF)
                val ratio = "%.2f".format(java.util.Locale.ROOT, com.jarves.mh.ui.obsidian.ObsidianFinesse.contrastWithWhite(fill))
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(com.jarves.mh.ui.obsidian.ObsidianFinesse.bubbleRadius),
                        color = fill,
                    ) {
                        androidx.compose.material3.Text(
                            "Corrige les deux",
                            color = com.jarves.mh.ui.obsidian.ObsidianFinesse.onAgentUserBubble,
                            style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                            modifier = androidx.compose.ui.Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                    androidx.compose.material3.Text(
                        "  $name $hex $ratio:1",
                        color = c.textSecondary,
                        style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }

    /** 2.2.0-beta2 (critic R3 N2): the same card under reduced motion — a still loader glyph, never a frozen arc. */
    @Test fun chatTypingStill() = shot(n("chat_typing_still"), dark) {
        CompositionLocalProvider(com.jarves.mh.ui.motion.LocalReducedMotion provides true) {
            Chat(thread, running = true, live = listOf(runningStep))
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V2b2ChatShotsLight : V2b2ChatShots("light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V2b2ChatShotsDark : V2b2ChatShots("dark", true)

/** 2.2 « pro » (critic R2 S3): the agent chat in RTL and at 150 % text, review shots only (their names match no golden). */
@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V2b2ChatShotsArDark : V2b2ChatShots("ar_dark", true)

/** 2.2.0-beta2: the Arabic light review panel of the montages (MONTAGE.md). */
@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class V2b2ChatShotsArLight : V2b2ChatShots("ar_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class V2b2ChatShotsFrDarkFont150 : V2b2ChatShots("dark_font150", true)
