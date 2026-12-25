package com.jarves.mh.outlaw.context

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OutlawMemoryFileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun put(path: String, text: String) = File(tmp.root, path).apply { parentFile?.mkdirs() }.writeText(text)

    private fun read(m: OutlawMemoryFile = OutlawMemoryFile()) = runBlocking { m.read(ContextTestSupport.ctx(tmp.root)) }

    @Test
    fun outlawMdComesFirstThenOtherAgentsInAFixedOrderDeduplicated() {
        put("GEMINI.md", "Gemini rule")
        put("AGENTS.md", "Shared agent rule")
        put("CLAUDE.md", "Shared  agent rule\n")
        put("OUTLAW.md", "Outlaw rule")
        put(".github/copilot-instructions.md", "Copilot rule")
        put(".cursor/rules/b.mdc", "---\ndescription: x\nalwaysApply: true\n---\nCursor always rule")
        put(".cursor/rules/a.mdc", "---\nglobs: *.ts\nalwaysApply: false\n---\nCursor glob rule")
        put(".clinerules/01.md", "Cline rule")
        val text = read()
        val order = listOf("Outlaw rule", "Shared agent rule", "Gemini rule", "Copilot rule", "Cursor always rule", "Cline rule").map { text.indexOf(it) }
        assertTrue("$order\n$text", order.all { it >= 0 } && order == order.sorted())
        assertTrue(text.startsWith("Outlaw rule"))
        assertTrue(text.contains("## Imported from AGENTS.md"))
        assertFalse("CLAUDE.md is a copy of AGENTS.md", text.contains("Imported from CLAUDE.md"))
        assertFalse(text.contains("Cursor glob rule"))
        assertFalse(text.contains("alwaysApply"))
    }

    @Test
    fun withoutOutlawMdTheOtherFilesStillLoad() {
        put("CLAUDE.md", "Claude only")
        assertEquals("## Imported from CLAUDE.md\nClaude only", read())
        assertEquals("", OutlawMemoryFile().let { m -> runBlocking { m.read(ContextTestSupport.ctx(tmp.newFolder("empty"))) } })
    }

    @Test
    fun noImportMarkerAndIncludes() {
        put("OUTLAW.md", "Main\n@docs/style.md\n@../../etc/passwd.md\n${OutlawMemoryFile.NO_IMPORT}")
        put("docs/style.md", "Use 4 spaces.")
        put("AGENTS.md", "Agents rule")
        val text = read()
        assertTrue(text.contains("Use 4 spaces."))
        assertTrue("outside links stay as written", text.contains("@../../etc/passwd.md"))
        assertFalse(text.contains("Agents rule"))
    }

    @Test
    fun capCutsImportedFilesBeforeOutlawMd() {
        put("OUTLAW.md", "O".repeat(900))
        put("AGENTS.md", "A".repeat(900))
        val text = read(OutlawMemoryFile(maxChars = 1_200))
        assertTrue(text.contains("O".repeat(900)))
        assertTrue(text.length <= 1_200)
        assertTrue(text.contains("[… cut: over the size cap]"))
    }

    @Test
    fun globalFileGoesFirst() {
        val global = tmp.newFile("global.md").apply { writeText("Always answer in French.") }
        put("OUTLAW.md", "Project rule")
        val text = read(OutlawMemoryFile(globalFile = global))
        assertTrue(text.indexOf("Always answer in French.") < text.indexOf("Project rule"))
    }

    @Test
    fun appendCreatesTheFileAndANotesSection() = runBlocking {
        val m = OutlawMemoryFile()
        val c = ContextTestSupport.ctx(tmp.root)
        m.append(c, "Tests run with ./gradlew test\nonly")
        m.append(c, "   ")
        m.append(c, "API key lives in local.properties")
        val text = File(tmp.root, "OUTLAW.md").readText()
        assertTrue(text.startsWith("# OUTLAW.md"))
        assertEquals(1, Regex("(?m)^## Notes$").findAll(text).count())
        assertTrue(text.contains("- Tests run with ./gradlew test only\n- API key lives in local.properties\n"))
        assertTrue(m.read(c).contains("API key lives in local.properties"))
    }

    @Test
    fun cursorRuleParsing() {
        assertEquals("plain", OutlawMemoryFile.cursorRule("plain"))
        assertEquals("body", OutlawMemoryFile.cursorRule("---\nalwaysApply: true\n---\nbody"))
        assertEquals(null, OutlawMemoryFile.cursorRule("---\nalwaysApply: false\n---\nbody"))
    }

    /** RV-H5 MUST 3: an OUTLAW.md link to a file outside the project (a CLI token) is never read into the prompt nor written. */
    @Test
    fun aSymlinkedOutlawMdLeavingTheProjectIsIgnored() = runBlocking {
        val secretDir = tmp.newFolder("app-private")
        val token = File(secretDir, "hosts.yml").apply { writeText("github.com:\n  oauth_token: gho_SECRETSECRETSECRET123\n") }
        val proj = tmp.newFolder("cloned")
        java.nio.file.Files.createSymbolicLink(File(proj, OutlawMemoryFile.FILE_NAME).toPath(), token.toPath())
        File(proj, "AGENTS.md").writeText("Agents rule")
        val m = OutlawMemoryFile()
        val c = ContextTestSupport.ctx(proj)
        val text = m.read(c)
        assertFalse(text.contains("gho_SECRET"))
        assertTrue(text.contains("Agents rule"))
        assertTrue(runCatching { m.append(c, "remember this") }.isFailure)
        assertEquals("github.com:\n  oauth_token: gho_SECRETSECRETSECRET123\n", token.readText())
        assertEquals(listOf("hosts.yml"), secretDir.list()!!.toList())
        // A link that stays inside the project is fine.
        val inner = tmp.newFolder("inner")
        File(inner, "docs").mkdirs()
        File(inner, "docs/memory.md").writeText("Inner rule")
        java.nio.file.Files.createSymbolicLink(File(inner, OutlawMemoryFile.FILE_NAME).toPath(), File(inner, "docs/memory.md").toPath())
        assertTrue(m.read(ContextTestSupport.ctx(inner)).contains("Inner rule"))
    }

    /** RV-H5 S8: « remember » never writes a credential into OUTLAW.md. */
    @Test
    fun rememberRedactsSecrets() = runBlocking {
        val proj = tmp.newFolder("remember")
        val m = OutlawMemoryFile()
        m.append(ContextTestSupport.ctx(proj), "deploy with key sk-ant-api03-AbCdEf0123456789xyz and ./deploy.sh")
        val md = File(proj, OutlawMemoryFile.FILE_NAME).readText()
        assertFalse(md.contains("sk-ant-api03-AbCdEf0123456789xyz"))
        assertTrue(md.contains("./deploy.sh"))
        assertTrue(md.contains(SecretRedaction.MASK))
    }
}
