package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.ux.AgentImport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** PB1-4 (RV-H8 SHOULD 5): `.outlaw/rules` is read; rules other agents keep are read in place, never copied. */
class PB1RulesTest {
    private val root: File = Files.createTempDirectory("pb1rules").toFile()
    private fun ctx() = ToolContext("r", "p", "proj", root, "/workspace/proj")

    @Test fun outlawRulesFolderReachesTheContextOnceAndAfterOutlawMd() = runBlocking {
        File(root, "OUTLAW.md").writeText("Projet Outlaw.\n<!-- outlaw:no-import -->\n")
        File(root, ".outlaw/rules").mkdirs()
        File(root, ".outlaw/rules/style.md").writeText("Toujours des tests.")
        File(root, ".outlaw/rules/copy.md").writeText("Projet Outlaw.\n<!-- outlaw:no-import -->\n")
        val text = OutlawMemoryFile().read(ctx())
        assertTrue(text, "Toujours des tests." in text)
        assertTrue(text.indexOf("Projet Outlaw.") < text.indexOf("Toujours des tests."))
        assertEquals("a copy of OUTLAW.md is not read twice", 1, Regex("Projet Outlaw").findAll(text).count())
    }

    @Test fun rulesOtherAgentsKeepAreNotCopied() {
        File(root, "CLAUDE.md").writeText("c")
        File(root, ".cursorrules").writeText("r")
        File(root, ".cursor/rules").mkdirs()
        File(root, ".cursor/rules/a.md").writeText("a")
        assertTrue(AgentImport.detect(root).none { it.to.startsWith(".outlaw/rules") })
    }
}
