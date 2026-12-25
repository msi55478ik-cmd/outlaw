package com.jarves.mh.atelier

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw Studio in the workspace: the folder mirrors what Outlaw uses, an agent's edit there is a PROPOSAL (live/ → the
 * card → applied with history; harness/ → one bench proposal), anything else is refused, and the folder is rewritten.
 */
class StudioWorkspaceTest {
    private class FakeHarness : StudioHarness {
        val files = linkedMapOf("OUTLAW.md" to "# Outlaw\n", "rules/court.md" to "Sois bref.\n")
        val proposals = ArrayList<Map<String, String?>>()
        override suspend fun files(): Map<String, String> = files
        override fun refuse(rel: String, content: String?): String? = com.jarves.mh.outlaw.selfimprove.HarnessSurface.refuse(rel, content)
        override suspend fun propose(summary: String, files: Map<String, String?>): String { proposals += files; return "proposition en attente" }
        override suspend fun test(): String = "testé"
        override suspend fun undoLast(): String = "annulé"
        override suspend fun status(): String = "Auto-amélioration active · harnais version 3"
    }

    private fun setup(port: AtelierTestKit.RecordingPort): Triple<AtelierStore, StudioWorkspace, FakeHarness> {
        val store = AtelierTestKit.store()
        val ops = AtelierTestKit.ops(store)
        val bridge = AtelierTestKit.bridge(ops, port)
        val h = FakeHarness()
        val effective = { AtelierTestKit.PROMPTS.associate { "prompts/$it.md" to "Tu es Outlaw.\n" } + mapOf("theme.json" to (store.read("theme.json") ?: AtelierTestKit.defaults("theme.json")!!)) }
        val ws = StudioWorkspace(effective, { store.history() }, { store.state.value.current }, h, applyAtelier = { slug, path, content, summary ->
            val body = org.json.JSONObject().put("op", if (content == null) "delete" else "set").put("path", path).put("summary", summary)
            if (content != null) body.put("content", content)
            bridge.handle("${slug}__cstudio1", body.toString())
        })
        return Triple(store, ws, h)
    }

    @Test fun renderLaysOutTheStudio() = runBlocking {
        val (_, ws, _) = setup(AtelierTestKit.allow())
        val dir = AtelierTestKit.tmp()
        ws.render(dir)
        for (f in listOf("MANIFEST.md", "HISTORY.md", "STATUS.md", "live/theme.json", "live/prompts/gemini.md", "harness/OUTLAW.md", "harness/rules/court.md", "bin/outlaw-studio", "bin/outlaw-run", "bin/outlaw-wait", "source/README.md")) {
            assertTrue(f, File(dir, f).isFile)
        }
        assertTrue(File(dir, "bin/outlaw-studio").canExecute())
        val manifest = File(dir, "MANIFEST.md").readText()
        for (w in listOf("outlaw-studio apply", "outlaw-studio test", "outlaw-studio undo", "hook d’approbation", "niveau 2")) assertTrue(w, manifest.contains(w))
        assertFalse("the scripts carry no Kotlin template leftovers", File(dir, "bin/outlaw-run").readText().contains("§"))
    }

    @Test fun aLiveEditIsAppliedAfterTheCardOnceStable() = runBlocking {
        val port = AtelierTestKit.allow()
        val (store, ws, _) = setup(port)
        val dir = AtelierTestKit.tmp()
        ws.render(dir)
        File(dir, "live/theme.json").writeText(AtelierTestKit.BLUE_THEME)
        assertTrue("a file seen once may still be half-written", ws.scan(dir, "proj").isEmpty())
        val out = ws.scan(dir, "proj")
        assertEquals(1, port.asks.size)
        assertTrue(out.single(), out.single().contains("appliqué"))
        assertEquals(0xFF3B82F6L, store.state.value.tokens.darkColors["accent"])
        assertTrue(File(dir, "STATUS.md").readText().contains("appliqué"))
    }

    @Test fun anInvalidOrRefusedEditKeepsTheOldValueAndTheFolderIsRestored() = runBlocking {
        val port = AtelierTestKit.deny()
        val (store, ws, _) = setup(port)
        val dir = AtelierTestKit.tmp()
        ws.render(dir)
        val original = File(dir, "live/theme.json").readText()
        File(dir, "live/theme.json").writeText("""{"typography":{"scale":12}}""")
        ws.scan(dir, "proj"); val out = ws.scan(dir, "proj")
        assertTrue(out.single(), out.single().contains("typography.scale"))
        assertEquals("invalid = no card", 0, port.asks.size)
        assertEquals(original, File(dir, "live/theme.json").readText())
        File(dir, "live/theme.json").writeText(AtelierTestKit.BLUE_THEME)
        ws.scan(dir, "proj"); val out2 = ws.scan(dir, "proj")
        assertTrue(out2.single(), out2.single().contains("refused"))
        assertTrue(store.state.value.tokens.isDefault)
        assertEquals(original, File(dir, "live/theme.json").readText())
        assertTrue(File(dir, "STATUS.md").readText().contains("typography.scale"))
    }

    @Test fun harnessEditsBecomeOneProposalAndOutsideFilesAreRefused() = runBlocking {
        val (_, ws, h) = setup(AtelierTestKit.allow())
        val dir = AtelierTestKit.tmp()
        ws.render(dir)
        File(dir, "harness/rules/court.md").writeText("Sois très bref.\n")
        File(dir, "harness/rules/nouveau.md").writeText("Lis MANIFEST.md d’abord.\n")
        File(dir, "live/hooks.json").writeText("{}")
        ws.scan(dir, "proj"); val out = ws.scan(dir, "proj")
        assertEquals(1, h.proposals.size)
        assertEquals(setOf("rules/court.md", "rules/nouveau.md"), h.proposals.single().keys)
        assertTrue(out.joinToString(), out.any { it.startsWith("live/hooks.json") && it.contains("refusé") })
        assertFalse("refused file removed", File(dir, "live/hooks.json").exists())
        assertEquals("the folder shows the harness Outlaw runs with", "Sois bref.\n", File(dir, "harness/rules/court.md").readText())
    }

    @Test fun gitExcludeIsAddedOnce() {
        val p = AtelierTestKit.tmp()
        File(p, ".git/info").mkdirs()
        StudioWorkspace.excludeFromGit(p); StudioWorkspace.excludeFromGit(p)
        assertEquals(1, File(p, ".git/info/exclude").readLines().count { it == "/.outlaw-harness/" })
    }

    @Test fun liveLogsShowTailAndExitCode() {
        val dir = AtelierTestKit.tmp()
        File(dir, "build.log").writeText("> Task :app\n\u001B[32mBUILD\u001B[0m SUCCESSFUL\n")
        val logs = StudioLogs({ listOf(dir) })
        val running = logs.scan().single()
        assertEquals(null, running.exitCode)
        assertEquals("BUILD SUCCESSFUL", running.tail.last())
        File(dir, "build.exit").writeText("0\n")
        assertEquals(0, logs.scan().single().exitCode)
    }
}
