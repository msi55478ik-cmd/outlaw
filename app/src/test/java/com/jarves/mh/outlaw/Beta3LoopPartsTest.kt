package com.jarves.mh.outlaw

import com.jarves.mh.outlaw.agent.DoomLoopDetector
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.runtime.AgentPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta3 chantier 3 (Guest 2026-10-24 15:54 PDT): PATH, smart truncation, doom-loop detector. Pure. */
class Beta3LoopPartsTest {
    private val base = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    @Test fun path_gainsTheThreeFolders_afterTheSystemOnes_once() {
        val p = AgentPath.compose(base, "/workspace/demo")
        assertEquals("$base:/workspace/demo/.outlaw-harness/bin:/root/.outlaw-studio/bin:/root/.outlaw-studio/scripts", p)
        assertEquals("idempotent", p, AgentPath.compose(p, "/workspace/demo"))
        assertEquals("an entry already there is kept where it is, not doubled",
            "$base:/root/.outlaw-studio/bin:/workspace/demo/.outlaw-harness/bin:/root/.outlaw-studio/scripts",
            AgentPath.compose("$base:/root/.outlaw-studio/bin", "/workspace/demo"))
        val dup = AgentPath.compose("/root/.outlaw-studio/bin:$base", "/workspace/demo/")
        assertEquals(1, dup.split(':').count { it == "/root/.outlaw-studio/bin" })
        assertTrue("system dirs stay first", p.startsWith("/usr/local/sbin:"))
    }

    @Test fun smartClip_keepsHead80_errors30_tail120_once_withMarkers() {
        val lines = (1..2_000).map { i -> if (i % 50 == 0) "e: Foo.kt:$i error: boom $i" else "line $i" }
        val c = OutputClip.smartClip(lines.joinToString("\n"), 10_000)
        val kept = c.split('\n')
        assertEquals("line 1", kept.first())
        assertTrue("the last line (an error line) closes it", c.trimEnd().endsWith("boom 2000"))
        assertTrue("head", "line 80\n" in c); assertFalse("after the head", "\nline 81\n" in c)
        assertTrue("tail starts at 1881", "\nline 1881\n" in c); assertFalse("\nline 1879\n" in c)
        val errors = kept.filter { it.startsWith("e: ") }
        assertEquals("line 50 (head) + 1900/1950/2000 (tail) + the first 30 in between", 1 + 3 + 30, errors.size)
        assertEquals("each kept once", errors.size, errors.toSet().size)
        assertTrue(Regex("… \\d+ lignes omises …").containsMatchIn(c))
        assertEquals("a short text is untouched", "a\nb", OutputClip.smartClip("a\nb", 10))
    }

    @Test fun smartClip_overlappingHeadAndTail_dedupe() {
        val text = (1..150).joinToString("\n") { "x$it" } + "\n" + "y".repeat(20_000)
        val c = OutputClip.smartClip(text, 1_000)
        assertEquals(1, c.split('\n').count { it == "x100" })
        assertFalse("no gap marker when nothing was dropped", "lignes omises" in c)
    }

    @Test fun doomLoop_sameBuildErrorThreeTimes_evenWithOtherLineNumbers() {
        val d = DoomLoopDetector()
        assertNull(d.record("shell", """{"command":"./gradlew assembleDebug"}""", ToolAccess.EXEC, true, "e: Main.kt:12:5 Unresolved reference: foo"))
        assertNull(d.record("shell", """{"command":"./gradlew assembleDebug --info"}""", ToolAccess.EXEC, true, "e: Main.kt:14:5 Unresolved reference: foo"))
        val note = d.record("shell", """{"command":"./gradlew :app:assembleDebug"}""", ToolAccess.EXEC, true, "> Task :app:compile\ne: Main.kt:19:9 Unresolved reference: foo")
        assertNotNull(note); assertTrue(note!!.contains("Same failure 3 times"))
        assertNull("a success never counts", DoomLoopDetector().record("shell", "{}", ToolAccess.EXEC, false, "e: x"))
    }

    @Test fun doomLoop_differentErrors_doNotTrigger() {
        val d = DoomLoopDetector()
        listOf("e: A.kt:1 Unresolved reference: a", "e: B.kt:1 Type mismatch", "e: C.kt:1 Unresolved reference: c").forEach {
            assertNull(d.record("shell", "{}", ToolAccess.EXEC, true, it))
        }
    }
}
