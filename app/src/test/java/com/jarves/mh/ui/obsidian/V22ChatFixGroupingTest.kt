package com.jarves.mh.ui.obsidian

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.workEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-chatfix (Guest 2026-10-26 13:03Z, 5 screenshots): an 18-min agy run showed every `ls`, `cat`, « Read file »,
 * « Manage subagents » as its own card. Quiet steps fold into one row; writes, failures, long or mutating commands stay.
 */
class V22ChatFixGroupingTest {
    private fun bash(cmd: String, ms: Long = 1_200L, failed: Boolean = false, done: Boolean = true) =
        ActivityItem("Bash", cmd, kind = ActivityKind.TOOL, tool = "Bash", isCommand = true, durationMillis = ms, failed = failed, isComplete = done)
    private fun tool(name: String, detail: String, ms: Long = 800L, failed: Boolean = false, output: String? = null) =
        ActivityItem(name, detail, kind = ActivityKind.TOOL, tool = name, durationMillis = ms, failed = failed, output = output)

    /** Guest's run, as agy 1.3.4 named its steps (« A exécuté ls…/null 5,3 s », « Read file 12 li… », « Manage task …kill ✗ »). */
    private val guestsRun = listOf(
        bash("ls -la /workspace/quiet-curie/ 2>/dev/null", 5_300L),
        tool("Read file", "{\"AbsolutePath\":\"/workspace/quiet-curie/README.md\"}"),
        bash("cat -n /workspace/quiet-curie/main.py | head -30"),
        bash("grep -n TODO /workspace/quiet-curie/main.py 2>/dev/null", 1_900L),
        tool("Manage subagents", "{\"Action\":\"list\"}"),
        tool("Invoke subagent", "{\"Prompt\":\"vérifie les tests\"}", 25_000L),
        tool("Read file", "{\"AbsolutePath\":\"/workspace/quiet-curie/test_main.py\"}"),
        bash("ls /workspace/quiet-curie/assets 2>/dev/null"),
        bash("wc -l main.py"),
        tool("Write file", "{\"TargetFile\":\"/workspace/quiet-curie/main.py\"}"),
        bash("python3 -m pytest -q", 41_000L),
        tool("Manage task", "{\"Action\":\"kill\",\"TaskId\":\"t-3\"}", failed = true, output = "error: task t-3 not found (already finished)"),
        bash("ls -la", 900L),
        bash("cat README.md", 700L),
        bash("sleep 2 && ls", 2_100L, done = false),
    )

    @Test fun guestsRunFoldsIntoOneQuietRowAndKeepsWhatMatters() {
        val e = workEntries(guestsRun)
        // 5 quiet steps → 1 row; the subagent keeps its card (critic R1 S7: real work, the one step that still asks); 3 more
        // quiet → 1 row; Write, the 41 s command and the failure stay; the last two quiet ones fold; the running one stays live.
        assertEquals(8, e.size)
        assertEquals(5, (e[0] as SmartTool.Entry.Actions).items.size)
        assertEquals("Invoke subagent", (e[1] as SmartTool.Entry.Single).item.tool)
        assertEquals(3, (e[2] as SmartTool.Entry.Actions).items.size)
        assertEquals("Write file", (e[3] as SmartTool.Entry.Single).item.tool)
        assertEquals("python3 -m pytest -q", (e[4] as SmartTool.Entry.Single).item.detail)
        assertTrue((e[5] as SmartTool.Entry.Single).item.failed)
        assertEquals(2, (e[6] as SmartTool.Entry.Actions).items.size)
        assertFalse((e[7] as SmartTool.Entry.Single).item.isComplete)
        // No step is lost or duplicated.
        assertEquals(guestsRun, e.flatMap { when (it) { is SmartTool.Entry.Single -> listOf(it.item); is SmartTool.Entry.Reads -> it.items; is SmartTool.Entry.Actions -> it.items } })
    }

    @Test fun onlyReadsStillReadAsFilesInspected() {
        // Items built from bare titles are notes (ActivityKind.GENERIC), never folded: the runtime marks real steps TOOL.
        assertEquals(2, workEntries(listOf(ActivityItem("Read", "a.kt"), ActivityItem("Read", "b.kt"))).size)
        val e = workEntries(listOf(tool("Read", "a.kt"), tool("Read file", "{\"AbsolutePath\":\"/w/b.kt\"}"), tool("Search", "{\"Query\":\"x\"}")))
        assertEquals(1, e.size)
        assertTrue(e[0] is SmartTool.Entry.Reads)
    }

    @Test fun whatIsQuiet() {
        fun q(item: ActivityItem) = SmartTool.isQuiet(item.tool, item.isCommand, item.detail, item.isComplete, item.failed, item.durationMillis)
        assertTrue(q(bash("ls -la 2>/dev/null")))
        assertTrue(q(bash("cd /workspace/p && git status")))
        assertTrue(q(bash("cat a.kt | head -30 | wc -l")))
        assertFalse("long", q(bash("ls -R /", 31_000L)))
        assertFalse("mutates", q(bash("rm -rf build")))
        assertFalse("mutates in a pipe", q(bash("cat a | sh")))
        assertFalse("writes a file", q(bash("ls > out.txt")))
        assertFalse("find -delete", q(bash("find . -delete")))
        assertFalse("git commit", q(bash("git commit -m x")))
        assertFalse("a build", q(bash("./gradlew assembleDebug", 5_000L)))
        assertFalse("failed", q(bash("ls", failed = true)))
        assertFalse("running", q(bash("ls", done = false)))
        assertFalse("write", q(tool("Write", "{\"TargetFile\":\"/w/a\"}")))
        assertFalse("edit", q(tool("Edit file", "{\"TargetFile\":\"/w/a\"}")))
        assertFalse("an unknown tool", q(tool("mcp_github_create_issue", "{}")))
        assertTrue(q(tool("Manage task", "{\"Action\":\"list\"}")))
        assertTrue(q(tool("Wait", "Wait 30s")))
        assertTrue(SmartTool.kind("List directory", false, "x") == SmartTool.Kind.READ)
        // Critic R1 S6 / S7: a script named like a reader, or starting a subagent, is never quiet.
        assertFalse(q(bash("./cat x")))
        assertFalse(q(bash(".outlaw/bin/ls")))
        assertFalse(q(bash("diff a b")))
        assertFalse(q(tool("Invoke subagent", "{\"Prompt\":\"x\"}", 2_000L)))
        // Critic R1 S9: agy's raw action words get the app's words.
        assertEquals(com.jarves.mh.R.string.chatfix_action_stop, com.jarves.mh.ui.bookkeepingActionRes("Manage task", "kill"))
        assertEquals(com.jarves.mh.R.string.chatfix_action_list, com.jarves.mh.ui.bookkeepingActionRes("manage_subagents", "list"))
        assertEquals(null, com.jarves.mh.ui.bookkeepingActionRes("Bash", "kill"))
        // Critic R2 S-1: the agy bridge's own form.
        assertEquals(com.jarves.mh.R.string.chatfix_action_stop, com.jarves.mh.ui.bookkeepingActionRes("Manage task", "Action: kill"))
    }

    @Test fun aFailedStepSaysWhyInPlainWords() {
        assertEquals(ToolFailure.Reason.TASK_GONE, ToolFailure.explain("Manage task", "error: task t-3 not found (already finished)", "{\"Action\":\"kill\"}").reason)
        assertEquals(ToolFailure.Reason.NOT_FOUND, ToolFailure.explain("Bash", "ls: cannot access 'x': No such file or directory", "ls x").reason)
        assertEquals(ToolFailure.Reason.COMMAND_NOT_FOUND, ToolFailure.explain("Bash", "sh: 1: godot: command not found", "godot").reason)
        assertEquals(ToolFailure.Reason.PERMISSION, ToolFailure.explain("Bash", "Permission denied", "cat /x").reason)
        assertEquals(ToolFailure.Reason.REFUSED, ToolFailure.explain("Bash", "The Outlaw approval channel is not available; the command was not run.", "ls").reason)
        assertEquals(ToolFailure.Reason.NO_SPACE, ToolFailure.explain("Bash", "write error: No space left on device", "cp").reason)
        assertEquals(ToolFailure.Reason.NETWORK, ToolFailure.explain("Bash", "curl: (6) Could not resolve host: x.org", "curl").reason)
        ToolFailure.explain("Bash", "Traceback…\nexit code: 2", "python3 x.py").let { assertEquals(ToolFailure.Reason.EXIT_CODE, it.reason); assertEquals(2, it.exitCode) }
        assertEquals(ToolFailure.Reason.UNKNOWN, ToolFailure.explain("Bash", "", "x").reason)
        // Critic R1 S8: no false reasons from substrings.
        assertEquals(ToolFailure.Reason.UNKNOWN, ToolFailure.explain("Bash", "no room left in the zoom bloom", "x").reason)
        assertEquals(ToolFailure.Reason.UNKNOWN, ToolFailure.explain("Bash", "pytest --timeout=30: 2 failed", "pytest").reason)
        assertEquals(ToolFailure.Reason.UNKNOWN, ToolFailure.explain("Bash", "process killed 0 tests", "x").reason)
        assertEquals(ToolFailure.Reason.NETWORK, ToolFailure.explain("Bash", "curl: (28) Connection timed out after 5000 ms", "curl").reason)
        assertEquals(ToolFailure.Reason.KILLED, ToolFailure.explain("Bash", "bash: line 1: 4242 Killed  java -jar x", "java").reason)
        assertEquals(ToolFailure.Reason.TIMEOUT, ToolFailure.explain("Bash", "Command timed out after 120 s", "x").reason)
        // Critic R2 N6: a compiler's « does not exist » is not a missing file.
        assertEquals(ToolFailure.Reason.UNKNOWN, ToolFailure.explain("Bash", "error: package com.x does not exist", "javac").reason)
    }
}
