package com.jarves.mh.b44

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B4.4 gap #1 (GAPS.md §2, Guest's rule « on supprime, on ne cache pas »): the orphan files no screen or engine ever
 * calls are gone with their tests, the disabled « point de restauration expiré » row of the message menu is gone (no
 * display-only row), and Gemini CLI's never-set MCP bridge hook (always null) is gone.
 */
class B44DeadCodeTest {
    private val main = "src/main/java/com/jarves/mh/"

    @Test fun theOrphanFilesAreGone() {
        val left = listOf(
            "outlaw/agent/Missions.kt",
            "outlaw/context/MissionWorktree.kt",
            "ui/v2arch/AskUserNotifier.kt",
            "ui/mention/RemoteSessions.kt",
            "ui/v2arch/V2ArchRows.kt",
        ).filter { File(main + it).exists() }
        assertTrue("still in the app: $left", left.isEmpty())
    }

    @Test fun theMessageMenuHasNoDisabledExpiredRow() {
        val chat = File(main + "ui/ChatScreen.kt").readText()
        assertFalse("the disabled expired row is still drawn", "l03_checkpoint_expired_label" in chat)
        assertFalse("a menu row that does nothing", "onClick = {}" in chat)
        val strings = File("src/main/res").walkTopDown().filter { it.name == "strings_l03.xml" }.filter { "l03_checkpoint_expired_label" in it.readText() }.toList()
        assertTrue("an unused string is left: $strings", strings.isEmpty())
    }

    @Test fun geminiHasNoNeverSetBridgeHook() {
        val gemini = File(main + "runtime/acp/AcpEngineGemini.kt").readText()
        assertFalse("the always-null MCP bridge hook is still there", "outlawMcpBridge" in gemini)
        assertFalse("its TODO is still there", "TODO(v22-mcp" in gemini)
    }
}
