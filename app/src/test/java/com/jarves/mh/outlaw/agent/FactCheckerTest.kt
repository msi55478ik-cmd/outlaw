package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** « Vérificateur de faits » (scope 22): a claim in the final message is proven only by a check that ran after the last edit. */
class FactCheckerTest {
    @Test fun scansFrenchAndEnglishClaims() {
        val kinds = ClaimScanner.scan("J'ai corrigé. Tous les tests passent et ça compile. Aucune régression. I ran the tests; build OK.").map { it.kind }
        assertEquals(
            listOf(ClaimScanner.Kind.TESTS_PASS, ClaimScanner.Kind.BUILDS, ClaimScanner.Kind.NO_REGRESSION, ClaimScanner.Kind.RAN_CHECKS, ClaimScanner.Kind.BUILDS),
            kinds,
        )
        assertTrue(ClaimScanner.scan("Voici le plan, rien de plus.").isEmpty())
        assertTrue(ClaimScanner.isCheckCommand("cd app && ./gradlew test"))
        assertTrue(ClaimScanner.isCheckCommand("python3 -m pytest -q"))
        assertFalse(ClaimScanner.isCheckCommand("ls -la"))
    }

    @Test fun aClaimWithNoCheckOrACheckBeforeTheLastEditIsUnproven() {
        val ev = RunEvidence()
        assertFalse(FactChecker.check("Les tests passent.", "r", ev).single().proven)
        ev.recordCheck("r", "npm test", 0, false)
        ev.recordWrite("r")
        val stale = FactChecker.check("Les tests passent.", "r", ev).single()
        assertFalse(stale.proven)
        assertTrue(stale.why.contains("après la dernière modification"))
        ev.recordCheck("r.sub1-verifier", "npm test", 1, false)
        assertTrue(FactChecker.check("tests pass", "r", ev).single().why.startsWith("contredit"))
        ev.recordCheck("r", "npm test", 0, false)
        assertTrue(FactChecker.check("tests pass", "r", ev).single().proven)
    }

    @Test fun anAgentsShellCheckIsAtMostPlausibleNeverProof() {
        // RV-H4 SHOULD 3: the agent's own shell "check" is recorded, but only a fixed check (gate / run_checks) proves.
        val ev = RunEvidence()
        ev.observe(EngineEvent.FilesChanged("r", listOf("a.kt")))
        ev.observe(EngineEvent.SubAgent("r", "r.sub1-worker", "worker", EngineEvent.ToolFinished("r.sub1-worker", ToolCall("1", "shell", """{"command":"./gradlew test"}"""), "ok", failed = false)))
        val r = FactChecker.check("ça compile", "r", ev).single()
        assertFalse(r.proven)
        assertTrue(r.plausible)
        ev.observe(EngineEvent.ToolFinished("r", ToolCall("2", "shell", """{"command":"echo pytest"}"""), "pytest", failed = false))
        assertFalse(FactChecker.check("les tests passent", "r", ev).single().proven)
        ev.observe(EngineEvent.ToolFinished("r", ToolCall("3", "shell", """{"command":"npm test"}"""), "1 failed", failed = true))
        val bad = FactChecker.check("les tests passent", "r", ev).single()
        assertFalse(bad.proven)
        assertFalse(bad.plausible)
        ev.recordCheck("r", "npm test", 0, false) // the gate's fixed check, after the last edit
        assertTrue(FactChecker.check("les tests passent", "r", ev).single().proven)
        assertEquals(listOf("a.kt"), ev.changedPaths("r"))
    }

    @Test fun unprovenClaimsAreNotedBeforeTheEndAndAVerifiedEndIsDowngraded() = runBlocking {
        val ev = RunEvidence()
        val out = mutableListOf<EngineEvent>()
        val e = FactCheckingEmitter(ev, { out += it })
        e.emit(EngineEvent.StepStarted("r", 1))
        e.emit(EngineEvent.Text("r", "Tous les tests "))
        e.emit(EngineEvent.Text("r", "passent."))
        e.emit(EngineEvent.RunEnded("r", RunEnd.VERIFIED, "objectif"))
        val note = out.filterIsInstance<EngineEvent.Note>().single()
        assertEquals(FactChecker.NOTE_TITLE, note.title)
        assertTrue(note.detail.contains("Tous les tests passent"))
        val end = out.last() as EngineEvent.RunEnded
        assertEquals(RunEnd.UNVERIFIED, end.end)
        assertTrue(out.indexOf(note) < out.indexOf(end))
    }

    @Test fun aProvenClaimLeavesTheEndAlone() = runBlocking {
        val ev = RunEvidence()
        val out = mutableListOf<EngineEvent>()
        val e = FactCheckingEmitter(ev, { out += it })
        ev.recordWrite("r")
        ev.recordCheck("r", "make test", 0, false)
        e.emit(EngineEvent.StepStarted("r", 3))
        e.emit(EngineEvent.Text("r", "Les tests passent."))
        e.emit(EngineEvent.RunEnded("r", RunEnd.VERIFIED))
        assertEquals(listOf(RunEnd.VERIFIED), out.filterIsInstance<EngineEvent.RunEnded>().map { it.end })
        assertTrue(out.none { it is EngineEvent.Note })
        assertTrue(e.lastVerdicts.single().proven)
    }
}
