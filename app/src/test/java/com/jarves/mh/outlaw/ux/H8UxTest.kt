package com.jarves.mh.outlaw.ux

import com.jarves.mh.hooks.AllowReplyWriter
import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.HunkLedger
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agent.AgentLoop
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.agent.RunResult
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.fs.DiffEngine
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Lane H8: the engine side of every UX hook, with real files (no Robolectric needed). */
class H8UxTest {
    private val root: File = Files.createTempDirectory("h8ux").toFile()
    private fun ctx(runId: String = "r1") = ToolContext(runId, "p1", "proj", root, "/workspace/proj")

    private val old = (1..30).joinToString("\n") { "line $it" } + "\n"
    private val new = old.replace("line 3\n", "LINE THREE\n").replace("line 25\n", "LINE 25\nadded\n")

    /** A WRITE tool whose preview is DiffEngine's diff and whose run writes [newText]. */
    private inner class FakeWrite(private val newText: String) : Tool {
        override val spec = ToolSpec("write_file", "w", "{}", ToolAccess.WRITE)
        override suspend fun preview(call: ToolCall, context: ToolContext) =
            ApprovalPreview(ApprovalKind.FILE_EDIT, "w", "a.txt", DiffEngine.unified(File(root, "a.txt").readText(), newText, "a.txt"))
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            File(root, "a.txt").writeText(newText)
            return ToolOutcome("wrote a.txt", "a.txt", changedPaths = listOf("a.txt"))
        }
    }

    @Test fun hunksParseAndSubsetApply() {
        val hunks = HunkReview.parse(DiffEngine.unified(old, new, "a.txt"))
        assertEquals(listOf("h1", "h2"), hunks.map { it.id })
        assertEquals("a.txt", hunks[0].path)
        assertEquals(new, HunkReview.applySubset(old, new, setOf(0, 1)))
        assertEquals(old, HunkReview.applySubset(old, new, emptySet()))
        val onlySecond = HunkReview.applySubset(old, new, setOf(1))
        assertTrue("line 3\n" in onlySecond && "added" in onlySecond && "LINE THREE" !in onlySecond)
    }

    @Test fun hunkToolKeepsOnlyTheHunksThePersonKept() = runBlocking {
        File(root, "a.txt").writeText(old)
        val tool = HunkReviewTool(FakeWrite(new), reviewed = { _, _ -> DiffEngine.unified(File(root, "a.txt").readText(), new, "a.txt") }) { _, _ -> listOf("h1") }
        val out = tool.run(ToolCall("c1", "write_file", "{}"), ctx())
        val now = File(root, "a.txt").readText()
        assertTrue("LINE THREE" in now)
        assertFalse("added" in now)
        assertTrue("REJECTED h2" in out.content)
    }

    @Test fun hunkToolWithoutSelectionWritesTheWholeChange() = runBlocking {
        File(root, "a.txt").writeText(old)
        HunkReviewTool(FakeWrite(new)) { _, _ -> null }.run(ToolCall("c2", "write_file", "{}"), ctx())
        assertEquals(new, File(root, "a.txt").readText())
    }

    @Test fun aCreatedFileWhoseHunksAreAllRejectedIsRemovedNotLeftEmpty() = runBlocking {
        // RV-H8 SHOULD 2: one change edits a.txt (kept) and creates b.txt (rejected).
        File(root, "a.txt").writeText(old)
        val two = object : Tool {
            override val spec = ToolSpec("apply_patch", "p", "{}", ToolAccess.WRITE)
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(
                ApprovalKind.FILE_EDIT, "p", "a.txt",
                DiffEngine.unified(old, new, "a.txt") + "\n" + DiffEngine.unified("", "neuf\n", "b.txt"),
            )
            override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
                File(root, "a.txt").writeText(new)
                File(root, "b.txt").writeText("neuf\n")
                return ToolOutcome("wrote", "2", changedPaths = listOf("a.txt", "b.txt"))
            }
        }
        val card = HunkReview.parse(two.preview(ToolCall("c", "apply_patch", "{}"), ctx()).diffPreview)
        val keep = card.filter { it.path == "a.txt" }.map { it.id }
        assertTrue(card.any { it.path == "b.txt" })
        HunkReviewTool(two, reviewed = { _, _ -> DiffEngine.unified(old, new, "a.txt") + "\n" + DiffEngine.unified("", "neuf\n", "b.txt") }) { _, _ -> keep }.run(ToolCall("c4", "apply_patch", "{}"), ctx())
        assertEquals(new, File(root, "a.txt").readText())
        assertFalse("the rejected new file is removed, not left empty", File(root, "b.txt").exists())
    }

    @Test fun budgetCapsAcceptPlainNumbersOnly() {
        // RV-H8b SHOULD 7
        assertEquals(50_000L, BudgetCaps.parse("50", "", "").maxTokens)
        assertEquals(1_500_000L, BudgetCaps.parse("", "1,5", "").maxCostMicros)
        assertEquals(2_000_000L, BudgetCaps.parse("2 000", "", "").maxTokens)
        assertNull(BudgetCaps.parse("1e9", "", "").maxTokens)
        assertNull(BudgetCaps.parse("Infinity", "", "").maxTokens)
        assertNull(BudgetCaps.parse("", "NaN", "").maxCostMicros)
    }

    @Test fun allRejectedWritesNothing() = runBlocking {
        File(root, "a.txt").writeText(old)
        val out = HunkReviewTool(FakeWrite(new), reviewed = { _, _ -> DiffEngine.unified(File(root, "a.txt").readText(), new, "a.txt") }) { _, _ -> emptyList() }.run(ToolCall("c3", "write_file", "{}"), ctx())
        assertEquals(old, File(root, "a.txt").readText())
        assertTrue("nothing was written" in out.content)
    }

    @Test fun acceptedHunksRideTheSingleAllowSinkAndTheInProcessLedger() {
        val dir = File(root, "approvals")
        File(dir, "requests").mkdirs()
        val id = "proj__h8test1"
        File(dir, "requests/$id.json").writeText("{}")
        assertTrue(AllowReplyWriter.allow(dir, id, AllowSource.CARD_TAP, acceptedHunks = listOf("h2")))
        assertEquals(listOf("h2"), HunkLedger.consume(dir, id))
        assertNull(HunkLedger.consume(dir, id))
        val reply = JSONObject(File(dir, "replies/$id.json").readText())
        assertEquals("allow", reply.getString("decision"))
        assertEquals("h2", reply.getJSONArray("acceptedHunks").getString(0))
    }

    @Test fun todoToolAndPlanList() = runBlocking {
        val out = TodoTool().run(ToolCall("t", "todo_write", """{"items":[{"id":"1","text":"a","state":"done"},{"id":"2","text":"b","state":"in_progress"}]}"""), ctx("rt"))
        assertEquals("Tâches 1/2", out.summary)
        assertEquals(2, TodoBoard.get("rt").size)
        assertNotNull(TodoBoard.reminder("rt"))
        assertEquals(3, TodoBoard.fromPlan("Plan :\n1. lire\n2. écrire\n- tester\nfin").size)
        assertEquals(ToolAccess.READ, TodoTool().spec.access)
    }

    @Test fun budgetParksAtTheCapAndOnlyThePersonContinues() = runBlocking {
        val inner = object : ModelProvider {
            override val config: ProviderConfig get() = error("unused")
            override fun stream(request: ModelRequest) = flowOf<ModelEvent>(ModelEvent.Usage(800, 400))
        }
        val guard = BudgetGuard({ BudgetCaps(maxTokens = 1000) })
        val p = guard.wrap(inner, "p1")
        val req = ModelRequest("gpt-4o-mini", "s", emptyList(), emptyList())
        assertTrue(p.stream(req).toList().none { it is ModelEvent.Failed })
        val second = p.stream(req).toList().single() as ModelEvent.Failed
        assertEquals(ProviderErrorKind.BUDGET, second.error.kind) // RV-H8b MUST 2: never the provider's QUOTA
        assertTrue(BudgetGuard.PARK_TEXT in second.error.message)
        assertTrue(guard.meter("p1").parked)
        guard.continueOnce("p1")
        assertTrue(p.stream(req).toList().none { it is ModelEvent.Failed })
        assertEquals(2400L, guard.meter("p1").tokens)
    }

    @Test fun mentionsResolveFilesFoldersAndNeverFetchUrls() {
        File(root, "src").mkdirs()
        File(root, "src/Main.kt").writeText("fun main() {}")
        File(root, "big.txt").writeText("x".repeat(40_000))
        val e = Mentions.expand("regarde @src/Main.kt et @src/ et @big.txt et @https://example.com/x et a@b.c", root)
        assertTrue("fun main() {}" in e.prompt)
        assertTrue("<mention folder=\"src/\">" in e.prompt)
        assertTrue("coupé à 16 ko" in e.prompt)
        assertTrue("web_fetch" in e.prompt)
        assertEquals(4, e.mentions.size)
        assertNull(Mentions.inside(root, "../etc"))
        assertEquals(listOf("src/"), Mentions.complete(root, "@sr"))
    }

    @Test fun commandsBuiltinsCustomAndRecipes() {
        File(root, ".outlaw/commands").mkdirs()
        File(root, ".outlaw/commands/fix-issue.md").writeText("---\ndescription: Corriger un ticket\n---\nCorrige le ticket #\$1 : \$ARGUMENTS")
        File(root, ".claude/commands").mkdirs()
        File(root, ".claude/commands/review.md").writeText("ne doit pas masquer le built-in")
        File(root, ".outlaw/recipes").mkdirs()
        File(root, ".outlaw/recipes/release.yaml").writeText("title: Release\nparameters:\n  - key: version\n    default: 1.0\nprompt: |\n  Prépare la version {{version}}.\n")
        val all = Commands.list(root)
        assertEquals(Commands.Source.BUILTIN, all.first { it.name == "review" }.source)
        val r = Commands.resolve("/fix-issue 42 vite", all) as Commands.Resolved.Prompt
        assertEquals("Corrige le ticket #42 : 42 vite", r.text)
        assertTrue((Commands.resolve("/plan ajoute un login", all) as Commands.Resolved.Prompt).planMode)
        assertEquals(Commands.Action.COST, (Commands.resolve("/cost", all) as Commands.Resolved.Act).action)
        assertEquals("Prépare la version 2.1.", (Commands.resolve("/release version=2.1", all) as Commands.Resolved.Prompt).text)
        assertNull(Commands.resolve("pas une commande", all))
        assertTrue(Commands.resolve("/nope", all) is Commands.Resolved.Unknown)
    }

    @Test fun repoExtensionsSkillsHooksPluginsImportSkillify() = runBlocking {
        val ext = RepoExtensions(File(root, "state"))
        File(root, ".outlaw/skills/deploy").mkdirs()
        File(root, ".outlaw/skills/deploy/SKILL.md").writeText("---\nname: deploy\ndescription: Déployer\n---\nÉtapes…")
        File(root, ".outlaw/hooks.json").writeText("""{"PreTool":[{"matcher":"shell","deny":"rm -rf","reason":"pas de rm -rf"}],"PostTool":[{"matcher":"write_file","context":"lance ktlint"}]}""")
        File(root, ".outlaw/plugins/p1").mkdirs()
        File(root, ".outlaw/plugins/p1/plugin.json").writeText("""{"name":"p1","version":"1","mcpServers":{"db":{}}}""")
        File(root, ".outlaw/plugins/p1/skills/lint").mkdirs()
        File(root, ".outlaw/plugins/p1/skills/lint/SKILL.md").writeText("Lint")
        assertEquals(listOf("deploy"), ext.skills(root).map { it.name })
        val plugin = ext.plugins(root).single()
        assertFalse(plugin.approved)
        ext.approve(plugin)
        assertEquals(listOf("deploy", "lint"), ext.skills(root).map { it.name })
        File(root, ".outlaw/plugins/p1/plugin.json").writeText("""{"name":"p1","version":"2"}""")
        assertFalse(ext.plugins(root).single().approved)
        val shell = object : Tool {
            var ran = false
            override val spec = ToolSpec("shell", "s", "{}", ToolAccess.EXEC)
            override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.COMMAND, "s", "x")
            override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { ran = true; return ToolOutcome("ok", "ok") }
        }
        val hooked = RepoHookTool(shell, ext.hooks(root))
        val out = hooked.run(ToolCall("c", "shell", """{"command":"rm -rf /"}"""), ctx())
        assertTrue(out.isError && !shell.ran)
        assertEquals(ToolAccess.EXEC, hooked.spec.access)
        val skill = SkillTool(ext).run(ToolCall("s", "skill", """{"name":"deploy"}"""), ctx())
        assertTrue("Étapes" in skill.content)
        File(root, "GEMINI.md").writeText("règles")
        File(root, ".mcp.json").writeText("{}")
        val cands = AgentImport.detect(root)
        // PB1-4: GEMINI.md is read in place by OutlawMemoryFile, never copied into .outlaw/rules.
        assertTrue(cands.none { it.from == "GEMINI.md" })
        assertEquals(listOf(".outlaw/mcp.json"), AgentImport.apply(root, cands.filter { it.from == ".mcp.json" }))
        val rel = Skillify.write(root, "Publier", Skillify.draft("Publier", "publie le site", listOf("build", "upload"), "en ligne"))
        assertTrue(File(root, rel).readText().contains("2. upload"))
    }

    @Test fun specWorkflowTicksAndOrdersTasks() {
        val d = File(root, ".outlaw/specs/login")
        d.mkdirs()
        File(d, "tasks.md").writeText("- [ ] 1. modèle\n- [ ] 2. écran (après 1)\n- [ ] 3. tests\n")
        val s = SpecWorkflow.load(d)
        assertEquals(listOf(1, 3), s.ready.map { it.number })
        assertTrue(SpecWorkflow.tick(d, 1))
        assertEquals(listOf(2, 3), SpecWorkflow.load(d).ready.map { it.number })
        assertEquals("1/3", SpecWorkflow.load(d).progress)
        assertNotNull(SpecWorkflow.commentsSteer("le plan", listOf(SpecWorkflow.Comment("étape 2", "plus court"), SpecWorkflow.Comment("x", " "))))
    }

    private fun providerConfigStub() = ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1")

    private val demander = ApprovalModeSource { ProjectApprovalMode.DEMANDER }

    private class FakeShell : Tool {
        var ran = false
        override val spec = ToolSpec("shell", "s", "{}", ToolAccess.EXEC)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.COMMAND, "ls", "ls")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome { ran = true; return ToolOutcome("a.txt", "ok") }
    }

    @Test fun bangCommandAsksInDemanderAndARefusalNeverRuns() = runBlocking {
        val shell = FakeShell()
        var asked = 0
        val gate = ToolGate(ApprovalPort { asked++; ApprovalVerdict.Refused(RefusalReason.TIMEOUT) })
        val events = ArrayList<EngineEvent>()
        val input = RunInput("rb", ctx("rb"), ProjectApprovalMode.AUTO, providerConfigStub(), "!ls")
        val res = ShellBang.run("ls", input, ToolRegistry(listOf(shell)), gate, demander) { events += it }
        assertEquals(1, asked)
        assertFalse(shell.ran)
        assertTrue(events.any { it is EngineEvent.Refused })
        assertEquals(RunEnd.DONE, res.end)
    }

    @Test fun uxLoopExpandsMentionsAndEmitsTodoSuggestionsRecap() = runBlocking {
        File(root, "n.txt").writeText("notes")
        var seen = ""
        val inner = object : AgentLoop { override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
            seen = input.prompt
            emit(EngineEvent.RunStarted(input.runId))
            val call = ToolCall("t1", "todo_write", """{"items":[{"text":"a","state":"pending"}]}""")
            TodoTool().run(call, input.context)
            emit(EngineEvent.ToolStarted(input.runId, call, "todo"))
            emit(EngineEvent.ToolFinished(input.runId, call, "Tâches 0/1", false))
            emit(EngineEvent.FilesChanged(input.runId, listOf("n.txt")))
            emit(EngineEvent.Text(input.runId, "C'est fait. Rien d'autre."))
            emit(EngineEvent.RunEnded(input.runId, RunEnd.DONE))
            return RunResult(RunEnd.DONE, emptyList(), 1)
        } }
        val ux = OutlawUx(File(root, "state"))
        val gate = ToolGate(ApprovalPort { ApprovalVerdict.Refused(RefusalReason.DENIED) })
        val loop = ux.loop(inner, ToolRegistry(emptyList()), gate, demander)
        val events = ArrayList<EngineEvent>()
        loop.run(RunInput("ru", ctx("ru"), ProjectApprovalMode.DEMANDER, providerConfigStub(), "lis @n.txt")) { events += it }
        assertTrue("notes" in seen)
        val notes = events.filterIsInstance<EngineEvent.Note>()
        assertTrue(notes.any { it.title == TodoBoard.NOTE_TITLE })
        assertTrue(Suggestions.parse(notes.first { it.title == Suggestions.NOTE_TITLE }.detail).contains("Lance les tests"))
        assertTrue(notes.first { it.title == UxLoop.RECAP_TITLE }.detail.startsWith("Terminé · 1 fichier modifié"))
        assertTrue(events.last() is EngineEvent.RunEnded)
        assertNotNull(Recap.last("p1"))
    }

    @Test fun runNotifierWords() {
        assertEquals("Terminé · Vérifié · proj", RunNotifier.textFor(RunEnd.VERIFIED, "proj", "r", "")!!.first)
        assertNull(RunNotifier.textFor(RunEnd.CANCELLED, "proj", "", ""))
        assertTrue(RunNotifier.textFor(RunEnd.PARKED, "p", "", BudgetGuard.PARK_TEXT)!!.first.startsWith(BudgetGuard.PARK_TEXT))
    }

    @Test fun webBridgeParsesPastedFiles() {
        val p = WebChatBridge.parse("bla\nFILE: src/a.kt\n```kotlin\nval x = 1\n```\n")
        assertEquals("src/a.kt", p.single().path)
        assertEquals("val x = 1\n", p.single().newText)
    }
}
