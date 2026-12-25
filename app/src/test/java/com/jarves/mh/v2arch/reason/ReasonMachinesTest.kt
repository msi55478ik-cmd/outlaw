package com.jarves.mh.v2arch.reason

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0 item 5: progressive skills, session directory + overlap warning, Reason Network contracts, outlaw-batch. */
class ReasonMachinesTest {
    private val dir: File = Files.createTempDirectory("rm").toFile()

    @After fun cleanup() { dir.deleteRecursively() }

    @Test fun skillsShowOneLineAndLoadTheBodyOnDemand() {
        val skills = File(dir, "skills").apply { mkdirs() }
        File(skills, "review").mkdirs()
        File(skills, "review/SKILL.md").writeText("---\nname: review\ndescription: Relire un diff avant de dire fini\n---\n# Étapes\n1. Lire le diff\nCORPS SECRET\n")
        File(skills, "gradle.md").writeText("# Construire avec Gradle sans démon\n\nDétails longs…\n")
        File(skills, ".cache.md").writeText("x")
        val cards = ProgressiveSkills.index(skills)
        assertEquals(listOf("gradle", "review"), cards.map { it.name })
        val prefix = ProgressiveSkills.prefixBlock(cards)
        assertTrue(prefix.contains("- review: Relire un diff avant de dire fini"))
        assertTrue(prefix.contains("- gradle: Construire avec Gradle sans démon"))
        assertFalse("bodies never in the prefix", prefix.contains("CORPS SECRET"))
        assertEquals("# Étapes\n1. Lire le diff\nCORPS SECRET\n", ProgressiveSkills.load(cards, "Review"))
        assertNull(ProgressiveSkills.load(cards, "absent"))
    }

    @Test fun sessionDirectoryNamesAndOverlap() {
        val d = SessionDirectory()
        val mine = SessionEntry("Antigravity", "Outlaw", "v2", SessionStatus.BUSY, "refonte", editing = setOf("app/Main.kt"))
        val other = SessionEntry("claude", "outlaw", "main", SessionStatus.BUSY, "tests", SessionTier.PULL, editing = setOf("./app//Main.kt"))
        val elsewhere = SessionEntry("gemini", "tacticam", "main", editing = setOf("app/Main.kt"))
        listOf(mine, other, elsewhere).forEach(d::upsert)
        assertEquals("outlaw-antigravity", mine.name)
        assertEquals(listOf("outlaw-claude"), d.overlaps(mine.name, "Outlaw", "app/Main.kt").map { it.name })
        val w = d.conflictWarnings(mine.name, "outlaw", "app/Main.kt") { s, f -> "Conflit\u00A0: la session $s modifie aussi $f" }
        assertEquals(listOf("Conflit\u00A0: la session outlaw-claude modifie aussi app/Main.kt"), w)
        assertTrue(d.overlaps(mine.name, "outlaw", "app/Other.kt").isEmpty())
    }

    @Test fun reasonNetworkIsOffByDefaultAndGuardsAttachments() {
        assertNull(ReasonNetwork.serverEntry(optedIn = false))
        assertTrue(ReasonNetwork.serverEntry(optedIn = true)!!.contains("https://mcp.reasonmachines.com/mcp"))
        val ok = File(dir, "notes.md").apply { writeText("bonjour") }
        val bin = File(dir, "a.bin").apply { writeBytes(byteArrayOf(0, 1, 2)) }
        val hidden = File(dir, ".env").apply { writeText("K=1") }
        val inDot = File(dir, ".git/config").apply { parentFile?.mkdirs(); writeText("x") }
        assertTrue(ReasonNetwork.checkAttachments(listOf(ok)).isEmpty())
        val r = ReasonNetwork.checkAttachments(listOf(ok, bin, hidden, inDot))
        assertEquals(3, r.size)
        assertEquals(1, ReasonNetwork.checkAttachments(List(11) { ok }).count { "max 10" in it })
        assertEquals(" [3 non lus]", ReasonNetwork.unreadSuffix(3, SessionTier.PULL) { "[$it non lus]" })
        assertEquals("", ReasonNetwork.unreadSuffix(3, SessionTier.TURN) { "[$it non lus]" })
        assertEquals("", ReasonNetwork.unreadSuffix(0, SessionTier.PULL) { "[$it non lus]" })
        assertFalse(" [3 non lus]".any { Character.getType(it) == Character.OTHER_SYMBOL.toInt() || Character.isSurrogate(it) })
    }

    @Test fun inboxFilesAreMode0600() {
        val f = ReasonNetwork.writeInbox(File(dir, "inbox"), "m1", "salut")
        val perms = Files.getPosixFilePermissions(f.toPath())
        assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), perms)
    }

    @Test fun outlawBatchReadsSeveralFilesInOrder() {
        val script = OutlawBatch.install(dir)
        assertTrue(script.canExecute())
        File(dir, "a.txt").writeText("A1\nA2\n")
        File(dir, "b.txt").writeText((1..5).joinToString("\n", postfix = "\n") { "B$it" })
        val p = ProcessBuilder("sh", script.path, "a.txt", "b.txt", "nope.txt").directory(dir)
            .apply { environment()["OUTLAW_BATCH_LINES"] = "3" }.redirectErrorStream(true).start()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        val out = p.inputStream.readBytes().decodeToString()
        assertTrue(out, out.indexOf("==> a.txt (2 lines) <==") < out.indexOf("==> b.txt (5 lines) <=="))
        assertTrue(out.contains("B3\n… 2 lines omitted …"))
        assertFalse(out.contains("B4"))
        assertTrue(out.contains("==> nope.txt (missing) <=="))
    }
}
