package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.5 ROOT STEER 1 (ORDERS item 10, ALTERNATIVES_1107 « budget vérifié avant de commencer, avec un arrêt pour la
 * journée ») — each agent has its own daily budget, across every project it works in: checked BEFORE any model call of a
 * run (a new run of an agent whose day is spent never reaches the provider), the agent is paused with the project-cap
 * card (« continuer ? »), only the person's « Continuer » gives one more day's worth, and the next local day starts at 0.
 */
class V025AgentBudgetTest {
    private val dir: File = Files.createTempDirectory("agent-budget").toFile()
    @After fun tearDown() { dir.deleteRecursively() }

    private val calls = AtomicInteger()
    private val inner = object : ModelProvider {
        override val config: ProviderConfig get() = error("unused")
        override fun stream(request: ModelRequest) = flow<ModelEvent> { calls.incrementAndGet(); emit(ModelEvent.Usage(800, 400)) }
    }
    private val req = ModelRequest("gpt-4o-mini", "s", emptyList(), emptyList())
    private var day = "2026-11-07"

    private fun budgets() = AgentDailyBudget(dir, today = { day })

    @Test fun anAgentWhoseDayIsSpentNeverReachesTheProviderInAnyProject() = runBlocking {
        val b = budgets().apply { setCap("a1", BudgetCaps(maxTokens = 1000)) }
        val guard = BudgetGuard({ BudgetCaps() }, agents = b)
        assertTrue(guard.wrap(inner, "p1", agentId = "a1").stream(req).toList().none { it is ModelEvent.Failed })
        assertEquals(1200L, b.today("a1").tokens)
        // A new run, in another project: checked before its first call — the provider is never called.
        val before = calls.get()
        val parked = guard.wrap(inner, "p2", agentId = "a1").stream(req).toList().single() as ModelEvent.Failed
        assertEquals(before, calls.get())
        assertEquals(ProviderErrorKind.BUDGET, parked.error.kind)
        assertTrue(parked.error.message, EngineTexts.current.agentPark in parked.error.message)
        assertTrue(guard.meter("p2").parked)
        // Another agent, or the person's own chat (no agent), is not stopped by a1's budget.
        assertTrue(guard.wrap(inner, "p2", agentId = "a2").stream(req).toList().none { it is ModelEvent.Failed })
        assertTrue(guard.wrap(inner, "p2").stream(req).toList().none { it is ModelEvent.Failed })
    }

    @Test fun onlyThePersonsContinueGoesOnAndOnlyForToday() = runBlocking {
        val b = budgets().apply { setCap("a1", BudgetCaps(maxTokens = 1000)) }
        val guard = BudgetGuard({ BudgetCaps() }, agents = b)
        val p = guard.wrap(inner, "p1", agentId = "a1")
        p.stream(req).toList()
        assertTrue(p.stream(req).toList().single() is ModelEvent.Failed)
        guard.continueOnce("p1")
        assertFalse(guard.meter("p1").parked)
        assertTrue(p.stream(req).toList().none { it is ModelEvent.Failed })
        // The next local day starts at zero, with the cap as set (no allowance carried over).
        day = "2026-11-08"
        assertEquals(0L, b.today("a1").tokens)
        assertEquals(1, b.today("a1").allowance)
        assertNull(b.over("a1"))
    }

    @Test fun capsAndTodaysSpendSurviveARestart() = runBlocking {
        val b = budgets().apply { setCap("a1", BudgetCaps(maxCostMicros = 50_000)) }
        BudgetGuard({ BudgetCaps() }, agents = b).wrap(inner, "p1", agentId = "a1").stream(req).toList()
        b.flush()
        val again = budgets()
        assertEquals(50_000L, again.cap("a1").maxCostMicros)
        assertEquals(1200L, again.today("a1").tokens)
        assertTrue(again.line("a1").isNotBlank())
    }

    @Test fun noCapNeverParks() = runBlocking {
        val guard = BudgetGuard({ BudgetCaps() }, agents = budgets())
        val p = guard.wrap(inner, "p1", agentId = "a1")
        repeat(5) { assertTrue(p.stream(req).toList().none { it is ModelEvent.Failed }) }
    }
}
