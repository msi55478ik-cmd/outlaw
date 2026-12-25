package com.jarves.mh.outlaw.brain

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B4.3 (Guest 2026-10-29: « maintenant les agents doivent avoir leur propre outils, repo GitHub, skills ») — each agent's
 * toolbox from its Cerveau: skills written as files in its own Linux folder and listed in its brief; each tool installed
 * with the pack's line and each repo cloned (--depth 1) only after the approval card (network: never « Toujours », never
 * silent); installed and cloned states from real checks; MCP listed only.
 */
class B43ToolboxTest {
    @get:Rule val tmp = TemporaryFolder()
    private val packs: List<ExpertPack> by lazy { ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText()) }

    private class FakeExec(val home: File?, val reply: (String) -> ExecResult = { ExecResult(0, "") }) : LinuxExec {
        val scripts = ArrayList<String>()
        override fun available() = home != null
        override fun guestHome() = home
        override fun toolsDir() = ExecDir(File("/tmp"), "/workspace/outlaw-tools")
        override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
            scripts += argv.last(); return reply(argv.last())
        }
    }

    private class FakePort(val verdict: ApprovalVerdict) : ApprovalPort {
        val asks = ArrayList<ApprovalAsk>()
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return verdict }
    }

    private fun tool(manager: String, install: String, name: String = "x") = PackTool("T-01", name, "r", "q", manager, install, "https://e.org")

    @Test fun everyShippedToolHasARunnableLineAndARealProbe() {
        var n = 0
        for (p in packs) for (t in p.toolbox.tools) {
            n++
            val s = AgentToolbox.installScript(t)
            assertTrue("${p.slug} ${t.id}: ${t.install}", s != null && s.isNotBlank())
            if (t.manager == "apt") assertTrue(s!!.contains("apt-get update") && s.indexOf("apt-get update") < s.lastIndexOf("install"))
            val (kind, name) = AgentToolbox.probe(t)
            assertTrue("${t.id} $kind/$name", kind in setOf("dpkg", "pip", "npm", "cmd") && name.isNotBlank() && ' ' !in name)
            assertTrue(AgentToolbox.checkScript(t.id, t).contains("OUTLAW_TOOL ${t.id} "))
        }
        assertTrue(n >= 110)
    }

    @Test fun probesNameWhatTheLineInstalls() {
        assertEquals("dpkg" to "ripgrep", AgentToolbox.probe(tool("apt", "`apt-get install -y ripgrep`")))
        assertEquals("pip" to "duckdb", AgentToolbox.probe(tool("pip", "`pip install duckdb` (dans un venv : `python3 -m venv ~/.venv`)")))
        assertEquals("pip" to "pandas", AgentToolbox.probe(tool("pip", "`pip install --user pandas==2.2`")))
        assertEquals("npm" to "@mermaid-js/mermaid-cli", AgentToolbox.probe(tool("npm", "`npm install -g @mermaid-js/mermaid-cli@11`")))
        assertEquals("cmd" to "oxipng", AgentToolbox.probe(tool("cargo", "`cargo install oxipng`")))
        assertEquals("cmd" to "osv-scanner", AgentToolbox.probe(tool("go", "`go install github.com/google/osv-scanner/v2/cmd/osv-scanner@latest`")))
        assertEquals("cmd" to "vale", AgentToolbox.probe(tool("binaire", "`curl -fsSL https://e.org/v.tgz | tar -xz -C ~/.local/bin vale`", name = "vale")))
        assertEquals("pip install duckdb", AgentToolbox.command("`pip install duckdb` (dans un venv : `python3 -m venv ~/.venv`)"))
        assertNull(AgentToolbox.command("   "))
    }

    @Test fun statesComeFromOneRealCheck() = runBlocking {
        val tools = listOf(tool("apt", "`apt-get install -y ripgrep`").copy(id = "A"), tool("pip", "`pip install duckdb`").copy(id = "B"))
        val exec = FakeExec(tmp.newFolder()) { ExecResult(0, "noise\nOUTLAW_TOOL A OK 14.1.0-1\nOUTLAW_TOOL B NO\n") }
        val s = AgentToolbox.states(exec, tools)
        assertEquals(1, exec.scripts.size)
        assertEquals(AgentToolbox.ToolState(true, "14.1.0-1"), s["A"])
        assertEquals(AgentToolbox.ToolState(false), s["B"])
        assertEquals(emptyMap<String, AgentToolbox.ToolState>(), AgentToolbox.states(FakeExec(null), tools))
        assertEquals(AgentToolbox.ToolState(true, null), AgentToolbox.parseChecks("OUTLAW_TOOL C OK present")["C"])
    }

    @Test fun installAndCloneAskEveryTimeAndRunOnlyOnYes() = runBlocking {
        val t = tool("apt", "`apt-get install -y ripgrep`")
        val no = FakePort(ApprovalVerdict.Refused(RefusalReason.DENIED, "non"))
        val exec = FakeExec(tmp.newFolder())
        assertEquals(AgentToolbox.Outcome.Refused, AgentToolbox.install(exec, no, "ag1", t, "Installer ripgrep"))
        assertTrue("nothing ran on a no", exec.scripts.isEmpty())
        val ask = no.asks.single()
        assertEquals(ApprovalKind.NETWORK, ask.preview.kind)
        assertFalse("never « Toujours »", ask.preview.canAlwaysAllow)
        assertEquals(AgentToolbox.installScript(t), ask.preview.commandOrPath)
        assertEquals("Installer ripgrep", ask.preview.summary)
        val yes = FakePort(ApprovalVerdict.Allowed(AllowSource.CARD_TAP))
        assertEquals(AgentToolbox.Outcome.Done, AgentToolbox.install(exec, yes, "ag1", t, "Installer ripgrep"))
        assertEquals(listOf(AgentToolbox.installScript(t)), exec.scripts)
        val failing = FakeExec(tmp.newFolder()) { ExecResult(100, "E: Unable to locate package") }
        assertTrue(AgentToolbox.install(failing, yes, "ag1", t, "x") is AgentToolbox.Outcome.Failed)
        assertEquals("no Linux: nothing asked", AgentToolbox.Outcome.Unavailable, AgentToolbox.install(FakeExec(null), FakePort(ApprovalVerdict.Allowed(AllowSource.CARD_TAP)), "ag1", t, "x"))

        val repo = PackRepo("G-01", "o/r", "https://github.com/o/r", "p", "README.md")
        val port = FakePort(ApprovalVerdict.Allowed(AllowSource.CARD_TAP))
        val e2 = FakeExec(tmp.newFolder())
        assertEquals(AgentToolbox.Outcome.Done, AgentToolbox.clone(e2, port, "ag1", repo, "Cloner o/r"))
        assertTrue(e2.scripts.single(), e2.scripts.single().contains("git clone --depth 1 'https://github.com/o/r' '/root/outlaw-agents/ag1/repos/o-r'"))
        assertEquals(ApprovalKind.NETWORK, port.asks.single().preview.kind)
        assertFalse(port.asks.single().preview.canAlwaysAllow)
        val bad = repo.copy(url = "https://evil.example/o/r; rm -rf /")
        assertEquals(AgentToolbox.Outcome.Unavailable, AgentToolbox.clone(e2, port, "ag1", bad, "x"))
        assertEquals("no card for a line it will not run", 1, port.asks.size)
    }

    @Test fun clonedStateIsReadFromDisk() {
        val home = tmp.newFolder()
        val repo = PackRepo("G-01", "o/r", "https://github.com/o/r", "p", "README.md")
        val dir = AgentToolbox.hostDir(home, "ag1")
        assertNull(AgentToolbox.clonedAt(dir, repo))
        val git = File(dir, "repos/o-r/.git").apply { mkdirs() }
        File(git, "HEAD").writeText("ref: refs/heads/main\n")
        File(git, "refs/heads").mkdirs(); File(git, "refs/heads/main").writeText("0123456789abcdef0123456789abcdef01234567\n")
        assertEquals("0123456", AgentToolbox.clonedAt(dir, repo))
    }

    @Test fun skillsAreFilesInTheAgentsFolderListedInItsBrief() {
        val home = tmp.newFolder()
        val p = packs.single { it.slug == "debogueur" }
        val written = AgentToolbox.syncFiles(home, "ag1", p)
        assertEquals(p.toolbox.skills.size, written.size)
        val dir = AgentToolbox.hostDir(home, "ag1")
        val first = File(dir, "skills/" + AgentToolbox.skillDir(p.toolbox.skills.first()) + "/SKILL.md").readText()
        assertTrue(first.startsWith("# " + p.toolbox.skills.first().name))
        assertTrue(first.contains(p.toolbox.skills.first().steps.first()))
        assertTrue(File(dir, AgentToolbox.MCP_FILE).readText().contains(p.toolbox.mcp.first().name))
        // A skill the person (or the agent) added stays; ours follow the Cerveau.
        File(dir, "skills/mon-skill").mkdirs(); File(dir, "skills/mon-skill/SKILL.md").writeText("# Le mien\n")
        val other = packs.single { it.slug == "redacteur" }
        AgentToolbox.syncFiles(home, "ag1", other)
        assertTrue(File(dir, "skills/mon-skill/SKILL.md").isFile)
        assertFalse(File(dir, "skills/" + AgentToolbox.skillDir(p.toolbox.skills.first())).exists())
        val lines = AgentToolbox.skillLines(home, "ag1")
        assertEquals(other.toolbox.skills.size + 1, lines.size)
        assertTrue(lines.all { it.contains(" — /root/outlaw-agents/ag1/skills/") && it.endsWith("/SKILL.md") })
        val brief = BrainBrief.compose(other, emptyList(), "écris un article", skills = lines)
        assertTrue(brief.length <= BrainBrief.BUDGET_CHARS)
        assertTrue(brief, brief.contains("/root/outlaw-agents/ag1/skills/") && brief.contains("Le mien"))
        AgentToolbox.syncFiles(home, "ag1", null)
        assertEquals(listOf("mon-skill"), File(dir, "skills").list()!!.filter { !it.startsWith(".") })
        assertFalse(File(dir, AgentToolbox.MCP_FILE).exists())
    }

    @Test fun theCerveauPageHasToolsAndReposWiredToTheApprovalCard() {
        val ui = File("src/main/java/com/jarves/mh/ui/myagents/AgentBrainUi.kt").readText()
        assertTrue(ui.contains("AgentToolbox.install(") && ui.contains("AgentToolbox.clone(") && ui.contains("AgentToolbox.states("))
        assertTrue(ui.contains("nativeApprovalPort()"))
        assertTrue(ui.contains("AGENT_TOOLS_TAG") && ui.contains("AGENT_REPOS_TAG"))
        val brain = File("src/main/java/com/jarves/mh/outlaw/brain/AgentBrain.kt").readText()
        assertTrue("skill files follow the Cerveau", brain.contains("AgentToolbox.syncFiles("))
        assertTrue("the brief lists them", brain.contains("AgentToolbox.skillLines("))
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = File("src/main/res/$dir/strings_f7_brain.xml").readText()
            for (k in listOf("f43_tools", "f43_repos", "f43_install", "f43_update", "f43_clone", "f43_ask_install", "f43_ask_clone", "f43_failed")) {
                assertTrue("$dir $k", xml.contains("name=\"$k\""))
            }
        }
    }
}
