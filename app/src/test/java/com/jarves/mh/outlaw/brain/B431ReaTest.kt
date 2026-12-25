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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B4.3.1 (Guest 2026-10-29 13:12 PDT « Il doit utiliser aussi le repo reverse engineering anything »): the ready-made
 * Rétro-ingénierie agent's Cerveau lists REA — Reverse Engineer Anything, https://github.com/morluto/rea (MIT) — in its
 * Repos, and, since REA ships an agent skill (.agents/skills/reverse-engineer-anything/SKILL.md), a skill of the pack
 * that points the agent at it once cloned. The clone stays behind the approval card (network, never « Toujours »,
 * nothing on a no). Defensive and authorized use only.
 */
class B431ReaTest {
    @get:Rule val tmp = TemporaryFolder()

    private val rea = "https://github.com/morluto/rea"
    private val skillPath = ".agents/skills/reverse-engineer-anything/SKILL.md"
    private val retro: ExpertPack by lazy {
        ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText()).single { it.slug == "retro-ingenierie-autorisee" }
    }

    private class FakeExec(val home: File?) : LinuxExec {
        val scripts = ArrayList<String>()
        override fun available() = home != null
        override fun guestHome() = home
        override fun toolsDir() = ExecDir(File("/tmp"), "/workspace/outlaw-tools")
        override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
            scripts += argv.last(); return ExecResult(0, "")
        }
    }

    private class FakePort(val verdict: ApprovalVerdict) : ApprovalPort {
        val asks = ArrayList<ApprovalAsk>()
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return verdict }
    }

    private fun reaRepo() = retro.toolbox.repos.singleOrNull { it.url == rea }

    @Test fun theRetroPackListsTheReaRepo() {
        val r = reaRepo()
        assertTrue("REA ($rea) in the retro pack's Repos: ${retro.toolbox.repos.map { it.url }}", r != null)
        assertEquals("morluto/rea", r!!.name)
        assertEquals(skillPath, r.readFirst)
        assertEquals("morluto-rea", AgentToolbox.repoDir(r))
        assertTrue("défensif: ${r.why}", r.why.contains("droit"))
    }

    @Test fun itsSkillIsListedAndPointsAtTheClonedSkillFile() {
        val s = retro.toolbox.skills.singleOrNull { "reverse engineer anything" in it.name.lowercase() }
        assertTrue("an REA skill in the retro pack: ${retro.toolbox.skills.map { it.name }}", s != null)
        val md = AgentToolbox.skillMarkdown(s!!)
        assertTrue(md, md.contains("repos/morluto-rea/$skillPath"))
        assertTrue("the clone goes through the Repos button (the approval card): $md", md.contains("«\u00a0Repos\u00a0»"))
        assertTrue("written cadre before anything: $md", md.contains("autorisation"))
        assertTrue("never a bypass: $md", md.contains("contournement"))
        val fr = (listOf(s.name, s.whenToUse, s.command, s.check) + s.steps + listOf(reaRepo()?.why.orEmpty())).joinToString("\n")
        assertFalse("straight apostrophe outside code: $fr", fr.replace(Regex("`[^`]*`"), "").contains("'"))
        assertFalse("a space (not NBSP) before : ; ? ! %: $fr", Regex(" [:;?!%]").containsMatchIn(fr.replace(Regex("`[^`]*`"), "")))
    }

    @Test fun cloningReaAsksEveryTimeAndRunsOnlyOnYes() = runBlocking {
        val r = reaRepo()!!
        val no = FakePort(ApprovalVerdict.Refused(RefusalReason.DENIED, "non"))
        val exec = FakeExec(tmp.newFolder())
        assertEquals(AgentToolbox.Outcome.Refused, AgentToolbox.clone(exec, no, "ag1", r, "Cloner morluto/rea"))
        assertTrue("nothing ran on a no", exec.scripts.isEmpty())
        assertEquals(ApprovalKind.NETWORK, no.asks.single().preview.kind)
        assertFalse("never « Toujours »", no.asks.single().preview.canAlwaysAllow)
        val yes = FakePort(ApprovalVerdict.Allowed(AllowSource.CARD_TAP))
        assertEquals(AgentToolbox.Outcome.Done, AgentToolbox.clone(exec, yes, "ag1", r, "Cloner morluto/rea"))
        assertTrue(exec.scripts.single(), exec.scripts.single().contains("git clone --depth 1 '$rea' '/root/outlaw-agents/ag1/repos/morluto-rea'"))
    }
}
