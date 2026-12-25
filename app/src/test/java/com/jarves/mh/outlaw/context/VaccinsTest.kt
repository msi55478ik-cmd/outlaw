package com.jarves.mh.outlaw.context

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaccinsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theSameErrorTwiceBecomesOneRule() = runBlocking {
        val v = Vaccins()
        val c = ContextTestSupport.ctx(tmp.root)
        assertNull(v.recordFailure(c, "shell", "bash: gradle: command not found (exit 127) in /root/demo/app"))
        val rule = v.recordFailure(c, "shell", "bash: gradle: command not found (exit 127) in /root/other")
        assertNotNull(rule)
        assertTrue(rule!!.text.contains("`shell` failed 2×"))
        assertTrue(rule.text.contains("gradle: command not found"))
        assertNull("a third time adds nothing", v.recordFailure(c, "shell", "bash: gradle: command not found (exit 127)"))
        assertEquals(1, v.list(c).size)
        // Another tool with the same text counts separately.
        assertNull(v.recordFailure(c, "git", "bash: gradle: command not found"))
        val md = File(tmp.root, ".outlaw/vaccins.md").readText()
        assertTrue(md.startsWith("# Vaccins"))
        assertTrue(md.contains("- [${rule.id}] "))
    }

    @Test
    fun addListRenderRemove() = runBlocking {
        val v = Vaccins()
        val c = ContextTestSupport.ctx(tmp.root)
        val a = v.add(c, "Never edit generated files under build/")!!
        val again = v.add(c, "never edit generated files   under build/")!!
        assertEquals(a.id, again.id)
        v.add(c, "Run ./gradlew, not gradle")
        assertEquals(2, v.list(c).size)
        val rendered = v.render(c, 1_000)
        assertEquals("- Never edit generated files under build/\n- Run ./gradlew, not gradle", rendered)
        assertTrue(v.render(c, 50).contains("more in .outlaw/vaccins.md"))
        assertTrue(v.remove(c, a.id))
        assertFalse(v.remove(c, a.id))
        assertEquals(listOf("Run ./gradlew, not gradle"), v.list(c).map { it.text })
    }

    @Test
    fun ruleCapDropsTheOldest() = runBlocking {
        val v = Vaccins(maxRules = 3)
        val c = ContextTestSupport.ctx(tmp.root)
        (1..4).forEach { v.add(c, "rule number $it") }
        assertEquals(listOf("rule number 2", "rule number 3", "rule number 4"), v.list(c).map { it.text })
    }

    @Test
    fun signatureIgnoresVariableParts() {
        assertEquals(
            Vaccins.signature("error: file '/a/b.kt' line 12 sha 0a1b2c3d4e"),
            Vaccins.signature("error: file '/x/y.kt' line 99 sha ffeeddccbb\nstack…"),
        )
        assertEquals("", Vaccins.signature("\n  \n"))
    }

    /** RV-H5 MUST 4: secret-shaped tokens never reach the counters, the rule file or the prompt. */
    @Test
    fun signatureRedactsSecrets() = runBlocking {
        val secrets = listOf(
            "sk-proj-AbCdEf0123456789xyzQWERTY", "ghp_1234567890abcdefABCDEF1234567890ab", "github_pat_11ABCDEFG0123456789_abcdef",
            "AIzaSyA1b2C3d4E5f6G7h8I9j0KlMnOpQrStUv", "xoxb-1234567890-abcdefghij", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0In0.c2lnbmF0dXJl",
            "hunter2pass", "Zx9kQ2mN7pL4vB8cR1tY6wE3uI0oPaSd",
        )
        val errors = listOf(
            "401 Unauthorized: invalid key ${secrets[0]} for this project",
            "remote: Invalid username or token ${secrets[1]}",
            "auth failed with ${secrets[2]}",
            "API key not valid: ${secrets[3]}",
            "slack said no to ${secrets[4]}",
            "Authorization: Bearer ${secrets[5]} rejected",
            "login failed password=${secrets[6]} for user",
            "unknown session ${secrets[7]}",
        )
        for ((err, secret) in errors.zip(secrets)) {
            val sig = Vaccins.signature(err)
            assertFalse("$secret leaked in « $sig »", sig.contains(secret))
            assertFalse(sig.contains(secret.take(12)))
        }
        // Ordinary errors keep their words (paths, kebab-case and hex are not "secrets").
        assertEquals("bash: gradle: command not found", Vaccins.signature("bash: gradle: command not found"))
        assertEquals(
            "Could not resolve org.jetbrains.kotlinx:kotlinx-coroutines-core:N.N.N",
            Vaccins.signature("Could not resolve org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3"),
        )
        // Through the real path: two failures with a key → a rule without the key, counters outside the project.
        val v = Vaccins(countsRoot = File(tmp.root, "app-files"))
        val proj = File(tmp.root, "proj").apply { mkdirs() }
        val c = ContextTestSupport.ctx(proj)
        v.recordFailure(c, "http", errors[0])
        assertNotNull(v.recordFailure(c, "http", errors[0]))
        val md = File(proj, ".outlaw/vaccins.md").readText()
        assertFalse(md.contains(secrets[0]))
        assertTrue(md.contains(SecretRedaction.MASK))
        val added = v.add(c, "Use token ${secrets[1]} for pushes")!!
        assertFalse(added.text.contains(secrets[1]))
        assertFalse(File(proj, ".outlaw/" + Vaccins.COUNTS).exists())
        assertFalse(Vaccins.countsFile(File(tmp.root, "app-files"), "demo").readText().contains(secrets[0]))
    }

    /** RV-H5 MUST 4: the counters are Outlaw's, not the project's (memory without a counts folder, app files with one). */
    @Test
    fun countersNeverLiveInTheProject() = runBlocking {
        val proj = File(tmp.root, "p2").apply { mkdirs() }
        val c = ContextTestSupport.ctx(proj)
        val mem = Vaccins()
        assertNull(mem.recordFailure(c, "shell", "make: *** No rule to make target"))
        assertFalse(File(proj, ".outlaw/" + Vaccins.COUNTS).exists())
        assertNotNull(mem.recordFailure(c, "shell", "make: *** No rule to make target"))
        val root = File(tmp.root, "counts")
        val persisted = Vaccins(countsRoot = root)
        assertNull(persisted.recordFailure(c, "git", "fatal: not a git repository"))
        // A new instance (app restart) keeps counting from the file.
        assertNotNull(Vaccins(countsRoot = root).recordFailure(c, "git", "fatal: not a git repository"))
        assertFalse(File(proj, ".outlaw/" + Vaccins.COUNTS).exists())
    }

    /** RV-H5 MUST 3: a `.outlaw` link to a folder outside the project is never read nor written. */
    @Test
    fun aSymlinkedOutlawFolderIsNeverFollowed() = runBlocking {
        val outside = File(tmp.root, "outside").apply { mkdirs() }
        File(outside, Vaccins.FILE).writeText("- [v-abcdef] leaked rule from elsewhere\n")
        val proj = File(tmp.root, "p3").apply { mkdirs() }
        java.nio.file.Files.createSymbolicLink(File(proj, Vaccins.DIR).toPath(), outside.toPath())
        val c = ContextTestSupport.ctx(proj)
        val v = Vaccins()
        assertTrue(v.list(c).isEmpty())
        assertEquals("", v.render(c, 1_000))
        assertNull(v.add(c, "a rule"))
        v.recordFailure(c, "shell", "boom")
        assertNull(v.recordFailure(c, "shell", "boom"))
        assertEquals(listOf(Vaccins.FILE), outside.list()!!.toList())
        assertEquals("- [v-abcdef] leaked rule from elsewhere\n", File(outside, Vaccins.FILE).readText())
        // A vaccins.md link leaving the project is ignored the same way.
        val p4 = File(tmp.root, "p4").apply { mkdirs() }
        File(p4, Vaccins.DIR).mkdirs()
        java.nio.file.Files.createSymbolicLink(File(p4, Vaccins.DIR + "/" + Vaccins.FILE).toPath(), File(outside, Vaccins.FILE).toPath())
        val c4 = ContextTestSupport.ctx(p4)
        assertTrue(v.list(c4).isEmpty())
        assertNull(v.add(c4, "another rule"))
        assertEquals("- [v-abcdef] leaked rule from elsewhere\n", File(outside, Vaccins.FILE).readText())
    }
}
