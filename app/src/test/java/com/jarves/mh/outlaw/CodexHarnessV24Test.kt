package com.jarves.mh.outlaw

import com.jarves.mh.outlaw.context.OutlawMemoryFile
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.fs.ViewImageTool
import com.jarves.mh.outlaw.ux.Commands
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.jarves.mh.outlaw.ux.OutlawUx
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** v24 — what Outlaw takes from Codex besides skills: AGENTS.md rules, the model prompt, /review, view_image. */
class CodexHarnessV24Test {
    private val root: File = Files.createTempDirectory("v24h").toFile()
    private fun ctx() = ToolContext("r1", "p1", "proj", root, "/workspace/proj")

    @Test fun agentsOverrideWinsAndNestedAgentsFilesAreListedWithTheirScope() = runBlocking {
        File(root, "AGENTS.md").writeText("root shared rules")
        File(root, "AGENTS.override.md").writeText("my local override")
        File(root, "server/api").mkdirs()
        File(root, "server/AGENTS.md").writeText("server rules")
        File(root, "server/api/AGENTS.override.md").writeText("api override")
        File(root, "server/api/AGENTS.md").writeText("api shared")
        File(root, "node_modules/x").mkdirs()
        File(root, "node_modules/x/AGENTS.md").writeText("dependency")
        File(root, ".hidden").mkdirs()
        File(root, ".hidden/AGENTS.md").writeText("hidden")
        val text = OutlawMemoryFile().read(ctx())
        assertTrue("my local override" in text)
        assertFalse("root shared rules" in text)
        assertEquals(listOf("server/AGENTS.md", "server/api/AGENTS.override.md"), OutlawMemoryFile.nestedAgentsFiles(root))
        assertTrue("- server/AGENTS.md" in text && "- server/api/AGENTS.override.md" in text)
        assertTrue("a more deeply nested one wins" in text)
        // Listed by path only: their text is read when the agent works in that folder.
        assertFalse("server rules" in text)
        assertFalse("node_modules" in text || ".hidden" in text)
    }

    @Test fun noNestedBlockWithoutNestedFiles() = runBlocking {
        File(root, "AGENTS.md").writeText("only root")
        val text = OutlawMemoryFile().read(ctx())
        assertTrue("only root" in text)
        assertFalse("Folder instructions" in text)
    }

    @Test fun theCodexProfilePromptIsCodexsOwnAdapted() {
        val f = listOf(File("src/main/assets/outlaw/prompts/codex.md"), File("app/src/main/assets/outlaw/prompts/codex.md")).first { it.isFile }
        val t = f.readText()
        assertTrue("codex-rs/core/gpt-5.2-codex_prompt.md" in t)
        assertTrue("NEVER revert existing changes you did not make" in t)
        assertTrue("git reset --hard" in t)
        assertTrue("default to a code review mindset" in t)
        assertTrue("still within the profile size guard", t.toByteArray().size <= 2_560)
    }

    @Test fun reviewFollowsCodexRules() {
        val r = Commands.BUILTINS.single { it.name == "review" }.template!!
        assertTrue("introduit par ce changement" in r)
        assertTrue("Bloquant" in r && "Urgent" in r && "À corriger" in r && "Mineur" in r)
        assertFalse("plain words, no codes", "[P1]" in r)
        assertTrue("langue de la personne" in r)
        assertTrue("Aucun problème trouvé" in r)
        assertTrue("git merge-base HEAD" in r)
        assertTrue("Ne modifie aucun fichier" in r)
    }

    @Test fun viewImageAttachesAProjectImageAndRefusesTheRest() = runBlocking {
        val png = File(root, "shot.png")
        png.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(100))
        val ok = ViewImageTool { com.jarves.mh.outlaw.tool.IgnoreRules.load(it) }.run(ToolCall("v", "view_image", """{"path":"shot.png"}"""), ctx())
        assertFalse(ok.isError)
        assertEquals(listOf(png.absolutePath), ok.imagePaths)
        File(root, "notes.txt").writeText("hello")
        val txt = ViewImageTool().run(ToolCall("v", "view_image", """{"path":"notes.txt"}"""), ctx())
        assertTrue(txt.isError && txt.imagePaths.isEmpty())
        val outside = ViewImageTool().run(ToolCall("v", "view_image", """{"path":"../../etc/passwd"}"""), ctx())
        assertTrue(outside.isError && outside.imagePaths.isEmpty())
    }

    /** RV-v24 MUST 2: a project rule that denies reading a file denies looking at it too. */
    @Test fun viewImageObeysTheProjectsReadRules() = runBlocking {
        File(root, "secrets").mkdirs()
        File(root, "secrets/passport.png").writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(10))
        val rules = com.jarves.mh.outlaw.tool.PermissionRules.parse("""{"deny":["read_file(secrets/*)"]}""")
        val reg = OutlawUx(File(root, "state")).tools(com.jarves.mh.outlaw.tool.ToolRegistry(emptyList()), ctx()) { rules }
        val out = reg["view_image"]!!.run(ToolCall("v", "view_image", """{"path":"secrets/passport.png"}"""), ctx())
        assertTrue(out.content, out.isError && out.imagePaths.isEmpty() && "DENIED" in out.content)
    }
}
