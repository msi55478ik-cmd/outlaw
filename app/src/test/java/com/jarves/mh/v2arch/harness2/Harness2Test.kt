package com.jarves.mh.v2arch.harness2

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0 item 4: the 8 bricks, the ledger (last 5 injected), the edit budget, the leakage + bloat critic, Apply / Rollback. */
class Harness2Test {
    private val proj: File = Files.createTempDirectory("app").toFile()
    private var now = 1_000L

    @After fun cleanup() { proj.deleteRecursively() }

    private fun loop() = Harness2Loop(proj, projectName = "monappli", clock = { now++ })

    @Test fun scaffoldCreatesTheEightBricksAndNeverOverwrites() {
        File(proj, ".outlaw-harness").mkdirs()
        File(proj, ".outlaw-harness/system_prompt.md").writeText("mine")
        val made = HarnessBrick.scaffold(proj)
        assertFalse("system_prompt.md" in made)
        assertEquals("mine", File(proj, ".outlaw-harness/system_prompt.md").readText())
        for (p in listOf("guardrails.yaml", "memory.json", "skills/", "tool_guidance.md", "scripts/", "subagents/", "plugins/", "plugins/ui/")) assertTrue(p, p in made)
        assertEquals(emptyList<String>(), HarnessBrick.scaffold(proj))
        assertEquals(HarnessBrick.SKILLS, HarnessBrick.of("skills/review/SKILL.md"))
        assertEquals(null, HarnessBrick.of("src/Main.kt"))
    }

    @Test fun ledgerRoundTripsAndInjectsTheLastFive() {
        val l = HarnessLedger(proj)
        repeat(7) { i -> l.append(LedgerEntry(i.toLong(), "skills", "h\"$i\n", "skills/a.md +1 −0", if (i % 2 == 0) "pass" else "fail", -i)) }
        val all = l.all()
        assertEquals(7, all.size)
        assertEquals("h\"3\n", all[3].hypothesis)
        assertEquals(-3, all[3].tokenDelta)
        val inj = l.injection()
        assertEquals(6, inj.lines().filter { it.isNotBlank() }.size)
        assertTrue(inj.contains("h\"6"))
        assertFalse(inj.contains("h\"1"))
        val line = l.file.readLines().first()
        for (k in listOf("timestamp", "component", "hypothesis", "diff_summary", "probe_status", "token_delta")) assertTrue(k, line.contains("\"$k\""))
    }

    @Test fun budgetIsOneOrTwoFiles() {
        HarnessBrick.scaffold(proj)
        val r = loop().propose(Harness2Loop.Proposal("trop", mapOf("skills/a.md" to "a", "skills/b.md" to "b", "skills/c.md" to "c")))
        assertTrue(r is Harness2Loop.ProposeResult.Rejected)
        assertTrue(loop().propose(Harness2Loop.Proposal("rien", emptyMap())) is Harness2Loop.ProposeResult.Rejected)
        assertEquals(listOf("rejected", "rejected"), HarnessLedger(proj).all().map { it.probeStatus })
    }

    @Test fun criticRefusesLeakageBloatAndEscapes() {
        HarnessBrick.scaffold(proj)
        val leak = loop().propose(Harness2Loop.Proposal("chemin", mapOf("system_prompt.md" to "Lis /workspace/monappli/src d’abord.")))
        assertTrue((leak as Harness2Loop.ProposeResult.Rejected).reasons.any { "chemin de projet" in it })
        val name = loop().propose(Harness2Loop.Proposal("nom", mapOf("tool_guidance.md" to "Pour MonAppli utilise gradle.")))
        assertTrue((name as Harness2Loop.ProposeResult.Rejected).reasons.any { "nom du projet" in it })
        val bloat = loop().propose(Harness2Loop.Proposal("long", mapOf("system_prompt.md" to "mot ".repeat(400))))
        assertTrue((bloat as Harness2Loop.ProposeResult.Rejected).reasons.any { "max 250" in it })
        val escape = loop().propose(Harness2Loop.Proposal("fuite", mapOf("../../etc/x" to "a")))
        assertTrue(escape is Harness2Loop.ProposeResult.Rejected)
        val outside = loop().propose(Harness2Loop.Proposal("hors", mapOf("notes.txt" to "a")))
        assertTrue(outside is Harness2Loop.ProposeResult.Rejected)
        // Memory and scripts may hold paths (not prompts).
        assertTrue(HarnessCritic.review(listOf(FileChange("memory.json", "", "{\"build\": \"/workspace/monappli\"}"))).isEmpty())
    }

    @Test fun proposeProbeApplyRollbackRestoresExactly() {
        HarnessBrick.scaffold(proj)
        val sp = File(proj, ".outlaw-harness/system_prompt.md")
        val before = sp.readText()
        val l = loop()
        val r = l.propose(Harness2Loop.Proposal("plus court", mapOf("system_prompt.md" to "# Harness\n\nPetits pas vérifiés.\n", "skills/review/SKILL.md" to "---\nname: review\n---\n")))
        val cand = (r as Harness2Loop.ProposeResult.Accepted).candidate
        assertEquals("system_prompt.md+skills", cand.component)
        assertFalse("no apply before the probe", l.apply())
        assertTrue(l.probe(passed = true, tokenDelta = -12))
        assertTrue(l.apply())
        assertEquals("# Harness\n\nPetits pas vérifiés.\n", sp.readText())
        assertTrue(File(proj, ".outlaw-harness/skills/review/SKILL.md").isFile)
        assertTrue(l.rollback())
        assertEquals(before, sp.readText())
        assertFalse("a file that did not exist is removed again", File(proj, ".outlaw-harness/skills/review/SKILL.md").exists())
        assertEquals(listOf("pending", "pass", "applied", "rolled_back"), l.ledger.all().map { it.probeStatus })
        assertEquals(-12, l.ledger.all()[1].tokenDelta)
    }

    @Test fun aFailedProbeCannotBeApplied() {
        HarnessBrick.scaffold(proj)
        val l = loop()
        l.propose(Harness2Loop.Proposal("essai", mapOf("tool_guidance.md" to "# Tool guidance\n\nUn seul outil à la fois.\n")))
        l.probe(passed = false, tokenDelta = 30)
        assertFalse(l.apply())
        assertTrue(l.rollback())
        assertEquals(listOf("pending", "fail", "rolled_back"), l.ledger.all().map { it.probeStatus })
    }

    @Test fun lineDiffCounts() {
        assertEquals(1 to 1, LineDiff.counts("a\nb\nc\n", "a\nB\nc\n"))
        assertEquals(2 to 0, LineDiff.counts("", "x\ny"))
    }
}
