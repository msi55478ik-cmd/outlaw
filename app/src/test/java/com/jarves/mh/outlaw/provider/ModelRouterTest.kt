package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.profile.Profiles
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRouterTest {
    private class Scripted(override val config: ProviderConfig, vararg turns: List<ModelEvent>) : ModelProvider {
        private val queue = ArrayDeque(turns.toList())
        val requests = ArrayList<ModelRequest>()
        override fun stream(request: ModelRequest): Flow<ModelEvent> {
            requests += request
            return flowOf(*(queue.removeFirstOrNull() ?: error("no turn left for ${config.id}")).toTypedArray())
        }
    }

    private val profiles = OutlawProfiles(Profiles.defaults { "prompt $it" })
    private val gem = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "g")
    private val ds = ProviderConfig(ProviderId.DEEPSEEK, "deepseek-chat", "d")
    private val ok = listOf(ModelEvent.TextDelta("ok"), ModelEvent.Finished(FinishReason.END_TURN))
    private fun fail(kind: ProviderErrorKind, retryAfter: Long? = null) = listOf<ModelEvent>(ModelEvent.Failed(ProviderError(kind, kind.name, retryAfter)))

    private fun run(router: ModelRouter, task: TaskKind = TaskKind.EDIT, notes: MutableList<RouterNote> = ArrayList()) =
        runBlocking { router.stream(WireFixtures.request(), task, "OUTLAW.md", "proj1", onNote = { notes += it }).toList() }

    @Test
    fun retriesBeforeAnyContentWithBackoffAndRetryAfter() {
        val p = Scripted(gem, fail(ProviderErrorKind.SERVER), fail(ProviderErrorKind.RATE_LIMIT, 9_000), ok)
        val sleeps = ArrayList<Long>()
        val notes = ArrayList<RouterNote>()
        val router = ModelRouter(profiles, { p }, RouterOptions(listOf(gem), failoverAfterRetryable = 5), RetryPolicy(jitterRatio = 0.0), sleep = { sleeps += it })
        val events = run(router, notes = notes)
        assertEquals(ok, events)
        assertEquals(listOf(2_000L, 9_000L), sleeps)
        assertEquals(2, notes.filterIsInstance<RouterNote.Retrying>().size)
        assertEquals(3, p.requests.size)
    }

    @Test
    fun authFailsOverToTheNextKeyWithTheTranscriptReshapedForItsDialect() {
        val g = Scripted(gem, fail(ProviderErrorKind.AUTH))
        val d = Scripted(ds, ok)
        val notes = ArrayList<RouterNote>()
        val router = ModelRouter(profiles, { if (it.id == ProviderId.GEMINI) g else d }, RouterOptions(listOf(gem, ds)), sleep = {})
        assertEquals(ok, run(router, notes = notes))
        assertEquals(ToolDialect.GEMINI_FUNCTIONS, g.requests.single().shape.dialect)
        assertEquals(ToolDialect.OPENAI_CHAT_COMPAT, d.requests.single().shape.dialect)
        assertEquals("deepseek-chat", d.requests.single().model)
        assertEquals(g.requests.single().messages, d.requests.single().messages)
        assertTrue(notes.single() is RouterNote.FailingOver)
    }

    @Test
    fun threeRetryableFailuresInARowFailOver() {
        val g = Scripted(gem, fail(ProviderErrorKind.NETWORK), fail(ProviderErrorKind.NETWORK), fail(ProviderErrorKind.NETWORK))
        val d = Scripted(ds, ok)
        val router = ModelRouter(profiles, { if (it.id == ProviderId.GEMINI) g else d }, RouterOptions(listOf(gem, ds)), sleep = {})
        assertEquals(ok, run(router))
        assertEquals(3, g.requests.size)
    }

    @Test
    fun failureAfterContentIsReturnedForAVisibleStepRetryNotRetriedHere() {
        val g = Scripted(gem, listOf(ModelEvent.TextDelta("moit"), ModelEvent.Failed(ProviderError(ProviderErrorKind.NETWORK, "cut"))))
        val router = ModelRouter(profiles, { g }, RouterOptions(listOf(gem, ds)), sleep = { error("no sleep expected") })
        val events = run(router)
        assertEquals(ModelEvent.TextDelta("moit"), events.first())
        assertEquals(ProviderErrorKind.NETWORK, (events.last() as ModelEvent.Failed).error.kind)
        assertEquals(1, g.requests.size)
    }

    @Test
    fun badRequestIsNeitherRetriedNorFailedOver() {
        val g = Scripted(gem, fail(ProviderErrorKind.BAD_REQUEST))
        val router = ModelRouter(profiles, { g }, RouterOptions(listOf(gem, ds)), sleep = {})
        assertEquals(ProviderErrorKind.BAD_REQUEST, (run(router).single() as ModelEvent.Failed).error.kind)
    }

    @Test
    fun quotaPilotRoutesCheapThenStrongAndThinkingOverrideWins() {
        val cheap = gem.copy(model = "gemini-2.5-flash-lite")
        val strong = gem.copy(model = "gemini-2.5-pro")
        val router = ModelRouter(profiles, { error("unused") }, RouterOptions(listOf(gem), quotaPilot = true, cheap = cheap, strong = strong, thinking = ThinkingOverride.OFF))
        assertEquals(cheap, router.pick(TaskKind.EDIT))
        assertEquals(strong, router.pick(TaskKind.PLAN))
        assertEquals(strong, router.pick(TaskKind.EDIT, escalate = true))
        val shaped = router.shape(strong, WireFixtures.request(), TaskKind.PLAN, "", "proj1")
        assertEquals(ThinkingSetting.OFF, shaped.shape.thinking)
        assertEquals("gemini-2.5-pro", shaped.model)

        val auto = ModelRouter(profiles, { error("unused") }, RouterOptions(listOf(gem)))
        assertEquals(ThinkingSetting("high", 16_384), auto.shape(gem, WireFixtures.request(), TaskKind.DEBUG, "", "proj1").shape.thinking)
    }

    @Test
    fun allProvidersExhaustedEndsWithTheParkWorthyErrorElseTheLast() {
        // RV-H2 SHOULD: the person's QUOTA followed by a spare key's AUTH parks the run (QUOTA), it does not fail it.
        val g = Scripted(gem, fail(ProviderErrorKind.QUOTA))
        val d = Scripted(ds, fail(ProviderErrorKind.AUTH))
        val router = ModelRouter(profiles, { if (it.id == ProviderId.GEMINI) g else d }, RouterOptions(listOf(gem, ds)), sleep = {})
        assertEquals(ProviderErrorKind.QUOTA, (run(router).single() as ModelEvent.Failed).error.kind)
        val g2 = Scripted(gem, fail(ProviderErrorKind.AUTH))
        val d2 = Scripted(ds, fail(ProviderErrorKind.MODEL_UNAVAILABLE))
        val router2 = ModelRouter(profiles, { if (it.id == ProviderId.GEMINI) g2 else d2 }, RouterOptions(listOf(gem, ds)), sleep = {})
        assertEquals(ProviderErrorKind.MODEL_UNAVAILABLE, (run(router2).single() as ModelEvent.Failed).error.kind)
    }

    @Test
    fun aSilentRetryDropsTheDeadAttemptsProviderStateAndUsage() {
        val dead = listOf(
            ModelEvent.ProviderState(null, com.jarves.mh.outlaw.core.OpaqueBlock(ToolDialect.GEMINI_FUNCTIONS, "thought", "OLD")),
            ModelEvent.Usage(1, 0),
            ModelEvent.Failed(ProviderError(ProviderErrorKind.NETWORK, "cut")),
        )
        val good = listOf(
            ModelEvent.ProviderState(null, com.jarves.mh.outlaw.core.OpaqueBlock(ToolDialect.GEMINI_FUNCTIONS, "thought", "NEW")),
            ModelEvent.TextDelta("ok"),
            ModelEvent.Usage(2, 1),
            ModelEvent.Finished(FinishReason.END_TURN),
        )
        val p = Scripted(gem, dead, good)
        val router = ModelRouter(profiles, { p }, RouterOptions(listOf(gem)), sleep = {})
        val events = run(router)
        assertEquals(good, events)
    }

    @Test
    fun contextTooLongGoesBackToTheLoopAndQuotaWithALongRetryAfterParksInsteadOfSleeping() {
        val g = Scripted(gem, fail(ProviderErrorKind.CONTEXT_TOO_LONG))
        val router = ModelRouter(profiles, { g }, RouterOptions(listOf(gem, ds)), sleep = { error("no sleep") })
        assertEquals(ProviderErrorKind.CONTEXT_TOO_LONG, (run(router).single() as ModelEvent.Failed).error.kind)

        val slow = Scripted(gem, fail(ProviderErrorKind.RATE_LIMIT, 3_600_000))
        val parked = ModelRouter(profiles, { slow }, RouterOptions(listOf(gem)), sleep = { error("no sleep") })
        val f = run(parked).single() as ModelEvent.Failed
        assertTrue(RetryPolicy().parks(f.error))
    }
}
