package com.jarves.mh.outlaw.ux

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IDEAS-1c: « Ce que l'agent a chargé » (IDEAS1-e) lists what the agent really loads. */
class LoadedContextTest {
    private val tmp: File = Files.createTempDirectory("loaded").toFile()
    private val root = File(tmp, "proj").apply { mkdirs() }
    private val ext = RepoExtensions(File(tmp, "state").apply { mkdirs() })

    @After fun done() { tmp.deleteRecursively() }

    @Test fun rulesFilesAndProjectMcpServersAreListed() {
        File(root, "OUTLAW.md").writeText("# regles")
        File(root, "AGENTS.md").writeText("# agents")
        File(root, ".mcp.json").writeText("""{"mcpServers": {"zeta": {"command": "z"}, "alpha": {"command": "a"}}}""")
        val lines = LoadedContext.collect(root, ext)
        assertEquals(listOf("OUTLAW.md", "AGENTS.md"), lines.filter { it.kind == LoadedContext.Kind.RULES }.map { it.name })
        assertEquals(listOf("alpha", "zeta"), lines.filter { it.kind == LoadedContext.Kind.MCP }.map { it.name })
        assertTrue(lines.all { it.active })
    }

    @Test fun anEmptyProjectLoadsNothing() {
        assertTrue(LoadedContext.collect(root, ext).isEmpty())
    }

    @Test fun aMissingFolderOrABrokenMcpFileIsNotAnError() {
        assertTrue(LoadedContext.collect(File(tmp, "absent"), ext).isEmpty())
        File(root, ".mcp.json").writeText("{ pas du json")
        assertTrue(LoadedContext.mcpNames(File(root, ".mcp.json")).isEmpty())
        assertTrue(LoadedContext.mcpNames(File(root, "none.json")).isEmpty())
    }
}
