package com.jarves.mh.ui

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.v022.LiveStatus
import com.jarves.mh.ui.v022.LiveStatus.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.jarves.mh.ui.v022.StepSummary as S

/** 0.2.2 item 3: the one mapping from the agent's real step to the live label (header pill, agents list, thread line). */
class V022LiveStatusTest {
    private fun tool(tool: String, detail: String = "", done: Boolean = false) =
        ActivityItem(title = tool, detail = detail, isComplete = done, kind = ActivityKind.TOOL, tool = tool)

    @Test fun eachRealStepHasItsOwnLabel() {
        assertEquals(Step.READS_MANY, LiveStatus.of(true, false, tool("Bash", "ls -la /workspace/app"), streaming = false))
        assertEquals(Step.READS_MANY, LiveStatus.of(true, false, tool("Bash", "cd app && rg auth src"), false))
        assertEquals(Step.TESTS, LiveStatus.of(true, false, tool("Bash", "./gradlew testDebugUnitTest"), false))
        assertEquals(Step.TESTS, LiveStatus.of(true, false, tool("Bash", "npm test"), false))
        assertEquals(Step.RUNS, LiveStatus.of(true, false, tool("Bash", "python3 build.py"), false))
        assertEquals(Step.SEARCHES, LiveStatus.of(true, false, tool("Bash", "curl -s https://example.com"), false))
        assertEquals(Step.SEARCHES, LiveStatus.of(true, false, tool("Search web", "météo Abidjan"), false))
        assertEquals(Step.READS, LiveStatus.of(true, false, tool("Read", "app/Main.kt"), false))
        assertEquals(Step.EDITS, LiveStatus.of(true, false, tool("Write", "app/Main.kt"), false))
        assertEquals(Step.BROWSES, LiveStatus.of(true, false, tool("Browser navigate", "example.com"), false))
    }

    @Test fun writesOnlyWhileTextStreamsAndWaitsWins() {
        assertEquals(Step.THINKS, LiveStatus.of(true, false, null, streaming = false))
        assertEquals(Step.THINKS, LiveStatus.of(true, false, tool("Bash", "ls", done = true), streaming = false))
        assertEquals(Step.TYPES, LiveStatus.of(true, false, tool("Bash", "ls", done = true), streaming = true))
        assertEquals(Step.READS_MANY, LiveStatus.of(true, false, tool("Bash", "ls"), streaming = true))
        assertEquals(Step.WAITS, LiveStatus.of(true, true, tool("Bash", "ls"), streaming = true))
        assertNull(LiveStatus.of(false, false, null, streaming = true))
    }

    @Test fun theFirstProgramOfAShellLine() {
        assertEquals("ls", LiveStatus.program("cd /workspace/x && ls -la"))
        assertEquals("rg", LiveStatus.program("timeout 30 rg foo"))
        assertEquals("git", LiveStatus.program("GIT_PAGER=cat git log"))
    }

    private fun cmd(c: String) = tool("Bash", c, done = true)

    /** Item 1b: each command reads as a plain phrase, similar steps group, internal folders never show. */
    @Test fun stepsReadAsPlainPhrases() {
        val K = S.Kind.values().associateBy { it.name }
        assertEquals(S.Row(S.Kind.BROWSED_DIR, "outlaw", 1, listOf("ls -la /workspace/quiet-lovelace/outlaw")), S.of(cmd("ls -la /workspace/quiet-lovelace/outlaw")))
        assertEquals(null, S.of(cmd("ls -la /workspace/quiet-lovelace")).arg)
        assertEquals(null, S.of(cmd("ls /workspace/quiet-lovelace/.outlaw-harness/harness/rules")).arg)
        assertEquals(S.Kind.READ_FILE to "Main.kt", S.of(cmd("sed -n 1,80p /workspace/x/app/Main.kt")).let { it.kind to it.arg })
        assertEquals(S.Kind.READ_FILE, S.of(cmd("cat README.md")).kind)
        assertEquals(S.Kind.SEARCHED_PROJECT to "auth", S.of(cmd("rg \"auth\" src")).let { it.kind to it.arg })
        assertEquals(S.Kind.SEARCHED_PROJECT, S.of(cmd("grep -rn token .")).kind)
        assertEquals(S.Kind.BROWSED_DIR, S.of(cmd("find . -name '*.kt'")).kind)
        assertEquals(S.Kind.LOOKED_CHANGES, S.of(cmd("git status")).kind)
        assertEquals(S.Kind.COMMITTED, S.of(cmd("git commit -m x")).kind)
        assertEquals(S.Kind.RAN_TESTS, S.of(cmd("./gradlew testDebugUnitTest")).kind)
        assertEquals(S.Kind.RAN_TESTS, S.of(cmd("npm test")).kind)
        assertEquals(S.Kind.FETCHED to "example.com", S.of(cmd("curl -s https://www.example.com/a")).let { it.kind to it.arg })
        assertEquals(S.Kind.RAN_COMMAND, S.of(cmd("python3 build.py")).kind)
        assertEquals(S.Kind.EDITED_FILE to "Main.kt", S.of(tool("Write", "/workspace/x/app/Main.kt", true)).let { it.kind to it.arg })
        assertEquals(K["READ_FILE"], S.of(tool("Read", "app/Main.kt", true)).kind)
        val rows = S.rows(listOf(cmd("ls a"), cmd("ls b"), cmd("ls c"), cmd("ls d"), cmd("cat x.kt"), cmd("cat y.kt"), cmd("cat z.kt"), cmd("npm test")))
        assertEquals(listOf(S.Kind.BROWSED_DIR to 4, S.Kind.READ_FILE to 3, S.Kind.RAN_TESTS to 1), rows.map { it.kind to it.count })
        assertEquals(4, rows[0].details.size)
        assertEquals("ls -la outlaw", S.cleanDetail("ls -la /workspace/quiet-lovelace/outlaw"))
    }
}
