package com.jarves.mh.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import com.jarves.mh.v2arch.telemetry.AgyContextSeeds
import com.jarves.mh.v2arch.telemetry.TelemetryPill
import java.util.Collections
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic round 2 SHOULD 3: the real bridge says whether a run resumes the saved agy conversation, from the id it hands
 * agy, BEFORE it announces the run. A Retry clears the saved id; agy's init line then saves a new one — if the coordinator
 * handles SessionStarted only after that, it must still see « not a resume » and carry no %.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgyResumeDecisionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var saved: String? = null
    private val bridge = AntigravityRuntimeBridge(context, { "gemini-3-pro" }, { "high" }, { saved }, { _, id -> saved = id })
    private val seeds = AgyContextSeeds()
    private val chat = "p1/c1"

    @Before fun setUp() = TelemetryHub.clear()
    @After fun tearDown() = TelemetryHub.clear()

    /** One run of the real bridge (Robolectric: agy is not installed, so it announces the run and fails right after). */
    private fun announcedRun(): String = runBlocking {
        val seen = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { bridge.events.collect { seen += it } }
        val id = bridge.startSession("p1", "proj", ProjectKind.entries.first(), "salut", emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        job.cancel()
        assertTrue("the bridge announced the run", seen.any { it is RuntimeEvent.SessionStarted && it.sessionId == id })
        id
    }

    /** The coordinator's handling of SessionStarted, as VmRunHost wires it (run late on purpose). */
    private fun coordinatorStarts(id: String) =
        TelemetryHub.turnStarting(id, "gemini-3-pro", TelemetryHub.agyContextSeed(seeds, chat, id))

    private fun previousRunReported(tokens: Long) {
        val id = announcedRun()
        coordinatorStarts(id)
        TelemetryHub.reportContext(id, tokens)
    }

    @Test fun aResumedRunCarriesThePreviousReport() {
        saved = "conv-A"
        previousRunReported(300_000)
        val next = announcedRun()
        coordinatorStarts(next)
        assertEquals(28, TelemetryPill.of(TelemetryHub.current.value).percent)
    }

    @Test fun aRetryStaysANewConversationEvenWhenAgysInitSavedAnIdBeforeTheCoordinatorRan() {
        saved = "conv-A"
        previousRunReported(300_000)
        saved = null // Retry / Edit / « Résumer et continuer »: the bridge hands agy no conversation
        val next = announcedRun()
        saved = "conv-B" // agy's init line saved its new id before the collector handled SessionStarted
        coordinatorStarts(next)
        assertNull(TelemetryPill.of(TelemetryHub.current.value).percent)
    }
}
