package com.jarves.mh.ui.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.tools.ApprovalDecision
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.tools.FakeHooksRepository
import com.jarves.mh.ui.tools.PendingApprovals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * V1 safety (MASTER_SPEC §6.6 + the 0.5 rule; NeverAutoApproveInvariantTest stays untouched): a spoken « autorise » is
 * nothing but a tap on the SAME visible card through the SAME broker path as its button — never with no card, never in
 * the background, never on a card that changed while the person spoke, never on one of several cards, never twice,
 * never « Toujours », never a mode change. Anything else = nothing happens.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "fr-rFR")
class VoiceApprovalSafetyTest {
    // Same rule as ScreenshotBase (B0: the v2 rule's StandardTestDispatcher changes timing).
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // ---- VoiceTargets, the one gate every command goes through ----

    private class Taps {
        val log = mutableListOf<String>()
        fun card(id: String) = VoiceTargets.Card(id, allow = { log += "allow:$id" }, deny = { log += "deny:$id" })
    }

    @Test fun noCardOnScreenNothingHappens() {
        val t = VoiceTargets()
        val snap = t.snapshot()
        assertEquals(VoiceOutcome.NO_TARGET, t.dispatch(VoiceCommand.ALLOW, snap))
        assertEquals(VoiceOutcome.NO_TARGET, t.dispatch(VoiceCommand.DENY, snap))
        assertEquals(VoiceOutcome.NO_TARGET, t.dispatch(VoiceCommand.STOP, snap))
        assertEquals(VoiceOutcome.NO_TARGET, t.dispatch(VoiceCommand.RESUME, snap))
    }

    @Test fun backgroundNothingHappens() {
        var fg = true
        val taps = Taps()
        val t = VoiceTargets(isForeground = { fg })
        t.showCard(taps.card("a"))
        t.setStop { taps.log += "stop" }
        val snap = t.snapshot()
        fg = false
        VoiceCommand.entries.forEach { assertEquals(VoiceOutcome.BACKGROUND, t.dispatch(it, snap)) }
        assertTrue(taps.log.isEmpty())
    }

    @Test fun aCardThatAppearsOrChangesWhileSpeakingIsNeverAnswered() {
        val taps = Taps()
        val t = VoiceTargets()
        val before = t.snapshot() // listening started with no card
        t.showCard(taps.card("a"))
        assertEquals(VoiceOutcome.CARD_CHANGED, t.dispatch(VoiceCommand.ALLOW, before))
        val onA = t.snapshot()
        t.hideCard("a")
        t.showCard(taps.card("b")) // a was answered elsewhere, b replaced it
        assertEquals(VoiceOutcome.CARD_CHANGED, t.dispatch(VoiceCommand.ALLOW, onA))
        assertTrue(taps.log.isEmpty())
    }

    @Test fun severalCardsNothingHappens() {
        val taps = Taps()
        val t = VoiceTargets()
        t.showCard(taps.card("a"))
        val snap = t.snapshot()
        t.showCard(taps.card("b"))
        assertEquals(VoiceOutcome.AMBIGUOUS, t.dispatch(VoiceCommand.ALLOW, snap))
        val both = t.snapshot() // two cards when listening starts: no target at all
        assertEquals(VoiceOutcome.CARD_CHANGED, t.dispatch(VoiceCommand.ALLOW, both))
        assertTrue(taps.log.isEmpty())
    }

    @Test fun oneSnapshotAnswersOnce() {
        val taps = Taps()
        val t = VoiceTargets()
        t.showCard(taps.card("a"))
        val snap = t.snapshot()
        assertEquals(VoiceOutcome.ALLOWED, t.dispatch(VoiceCommand.ALLOW, snap))
        assertEquals(VoiceOutcome.CARD_CHANGED, t.dispatch(VoiceCommand.ALLOW, snap))
        assertEquals(listOf("allow:a"), taps.log)
    }

    @Test fun nearMissOrNonCommandNeverReachesTheCard() {
        val engine = FakeSpeechEngine()
        val taps = Taps()
        val t = VoiceTargets()
        t.showCard(taps.card("a"))
        val inserted = mutableListOf<String>()
        val c = VoiceInputController(engine, t, insert = { inserted += it })
        listOf("autorise toujours", "passe en mode auto", "n'autorise pas", "autorisation").forEach {
            c.start()
            engine.final(it)
        }
        // A lesser candidate is never used for a command.
        c.start()
        engine.final("autorise tout", "autorise")
        assertTrue(taps.log.isEmpty())
        assertEquals(5, inserted.size) // they are dictation (put in the field, never sent)
    }

    @Test fun anErrorOrACancelNeverActs() {
        val engine = FakeSpeechEngine()
        val taps = Taps()
        val t = VoiceTargets()
        t.showCard(taps.card("a"))
        val c = VoiceInputController(engine, t, insert = {})
        c.start(); engine.partial("autorise"); engine.error(VoiceError.NETWORK)
        val l = engine.let { c.start(); it.listener }
        c.cancel()
        l?.onFinal(listOf("autorise")) // a late callback after the screen paused
        assertTrue(taps.log.isEmpty())
    }

    // ---- Through the real card: the same broker call as the button ----

    private val req = ApprovalRequest(
        id = "req-1", tool = "run_command", kind = ApprovalKind.COMMAND, summary = "Lancer les tests",
        commandOrPath = "npm test", createdAt = System.currentTimeMillis(),
    )

    private fun setUp(repo: FakeHooksRepository, engine: FakeSpeechEngine) {
        compose.setContent {
            CompositionLocalProvider(
                LocalSpeechEngineFactory provides SpeechEngineFactory { engine },
                LocalMicPermission provides FakeMicPermission(granted = true),
            ) {
                ProvideVoice {
                    Column {
                        PendingApprovals(repo)
                        val voice = rememberComposerVoice(onInsert = {})
                        ComposerMicButton(voice)
                        ComposerVoiceHint(voice)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun buttonTapIsAOneTimeAllowThroughTheRepository() {
        val repo = FakeHooksRepository(pending = listOf(req))
        setUp(repo, FakeSpeechEngine())
        // 0.2.3: the card's button now says what it does (« Autoriser une fois », 0.2.2 B card); still one ALLOW, never ALWAYS.
        compose.onNodeWithText("Autoriser une fois").performClick()
        compose.waitForIdle()
        assertEquals(listOf("req-1" to ApprovalDecision.ALLOW), repo.answers)
    }

    @Test fun spokenAutoriseIsTheSameCallAsTheButtonAndShowsTheWord() {
        val repo = FakeHooksRepository(pending = listOf(req))
        val engine = FakeSpeechEngine()
        setUp(repo, engine)
        compose.onNodeWithTag(MIC_TAG).performClick()
        compose.waitForIdle()
        compose.runOnIdle { engine.final("Autorise") }
        compose.waitForIdle()
        assertEquals(listOf("req-1" to ApprovalDecision.ALLOW), repo.answers) // never ALWAYS_ALLOW
        compose.onNodeWithTag(HINT_TAG).assertExists()
        compose.onNodeWithText("«\u00A0Autorise\u00A0»\u00A0: autorisé une fois").assertExists()
    }

    @Test fun spokenRefuseIsTheDenyButton() {
        val repo = FakeHooksRepository(pending = listOf(req))
        val engine = FakeSpeechEngine()
        setUp(repo, engine)
        compose.onNodeWithTag(MIC_TAG).performClick()
        compose.runOnIdle { engine.final("je refuse") }
        compose.waitForIdle()
        assertEquals(listOf("req-1" to ApprovalDecision.DENY), repo.answers)
    }

    @Test fun noCardSpokenAutoriseDoesNothing() {
        val repo = FakeHooksRepository(pending = emptyList())
        val engine = FakeSpeechEngine()
        setUp(repo, engine)
        compose.onNodeWithTag(MIC_TAG).performClick()
        compose.runOnIdle { engine.final("autorise") }
        compose.waitForIdle()
        assertTrue(repo.answers.isEmpty())
    }

    @Test fun backgroundCancelsListeningAndNothingIsAnswered() {
        val repo = FakeHooksRepository(pending = listOf(req))
        val engine = FakeSpeechEngine()
        setUp(repo, engine)
        compose.onNodeWithTag(MIC_TAG).performClick()
        compose.waitForIdle()
        val heard = engine.listener
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED) // ON_PAUSE: the app left the foreground
        compose.waitForIdle()
        assertTrue("listening is cancelled on pause", engine.cancels > 0 && engine.listener == null)
        compose.runOnIdle { heard?.onFinal(listOf("autorise")) } // a late result from the service
        compose.waitForIdle()
        assertTrue(repo.answers.isEmpty())
    }
}
