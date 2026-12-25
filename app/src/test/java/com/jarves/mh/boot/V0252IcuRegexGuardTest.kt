package com.jarves.mh.boot

import com.jarves.mh.outlaw.devtools.CrashLog
import com.jarves.mh.outlaw.team.TeamWork
import com.jarves.mh.ui.myagents.TeamWorkStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.5.2 (Guest 8 nov. 6:15, itel P55+, « Envoyer le rapport »): ExceptionInInitializerError at TeamWorkStore.init on
 * the main thread. TeamWork's doneWords used the inline flag (?U) (UNICODE_CHARACTER_CLASS): the JVM takes it, Android's
 * ICU regex throws at Pattern.compile, so the object's static init died and took the shell with it.
 *
 * Guard: no app source may use a regex construct Android's ICU rejects while the JVM accepts it — inline (?U) / (?u) /
 * (?d), UNICODE_CHARACTER_CLASS, UNIX_LINES, CANON_EQ, \p{javaXxx}. And a broken Équipe class or file never kills the shell.
 */
class V0252IcuRegexGuardTest {
    /** Every shipped source set (main and flavours), never the tests. */
    private fun srcRoots(): List<File> = listOf(File("src"), File("app/src")).filter { it.isDirectory }.take(1)
        .flatMap { it.listFiles().orEmpty().toList() }
        .filter { it.isDirectory && !it.name.startsWith("test") && !it.name.startsWith("androidTest") }

    private val banned = listOf(
        Regex("""\(\?[a-zA-Z-]*[uUd][a-zA-Z-]*[):]""") to "inline flag u/U/d (ICU knows only i m s x w)",
        Regex("""UNICODE_CHARACTER_CLASS""") to "UNICODE_CHARACTER_CLASS",
        Regex("""Pattern\.UNIX_LINES|RegexOption\.UNIX_LINES""") to "UNIX_LINES",
        Regex("""Pattern\.CANON_EQ|RegexOption\.CANON_EQ""") to "CANON_EQ",
        Regex("""\\p\{java""") to "\\p{javaXxx} class",
    )

    @Test fun noRegexConstructAndroidIcuRejects() {
        val roots = srcRoots()
        assertTrue("app sources not found from ${File(".").absolutePath}", roots.isNotEmpty())
        val hits = mutableListOf<String>()
        var files = 0
        roots.forEach { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.forEach { f ->
                files++
                f.readLines().forEachIndexed { i, line ->
                    banned.forEach { (re, what) -> if (re.containsMatchIn(line)) hits += "${f.relativeTo(root)}:${i + 1} $what" }
                }
            }
        }
        assertTrue("scanned only $files files", files > 100)
        assertEquals("regex constructs Android's ICU rejects:\n" + hits.joinToString("\n"), emptyList<String>(), hits)
    }

    @Test fun saysDoneStillReadsEveryLanguage() {
        listOf("Terminé.", "C’est fait", "c'est fait", "Done — tests pass.", "FINISHED", "listo", "Готово!", "сделано", "完成了", "انتهيت", "काम पूरा", "(fini)")
            .forEach { assertTrue(it, TeamWork.saysDone(it)) }
        listOf("Je finis la page", "unfinished", "pas encore fini", "not done yet", "no he terminado", "Готовой", "", null)
            .forEach { assertFalse("$it", TeamWork.saysDone(it)) }
    }

    @Test fun brokenTeamClassOrFileNeverKillsTheShell() {
        val dir = Files.createTempDirectory("v0252").toFile()
        try {
            TeamWorkStore.resetForTest()
            TeamWorkStore.init(dir) { throw ExceptionInInitializerError(IllegalArgumentException("(?U) not supported")) }
            assertEquals(TeamWork.Board(), TeamWorkStore.board.value)
            val crash = File(dir, CrashLog.DIR).listFiles().orEmpty()
            assertEquals(1, crash.size)
            assertTrue(crash[0].readText().contains("ExceptionInInitializerError"))
            // an edit that hits the broken class is dropped, never thrown
            val before = TeamWorkStore.board.value
            assertEquals(before, TeamWorkStore.update { throw NoClassDefFoundError("com.jarves.mh.outlaw.team.TeamWork") })
            // a real file still loads after a reset
            TeamWorkStore.resetForTest()
            File(dir, "outlaw-agents").mkdirs()
            File(dir, "outlaw-agents/team-work.json").writeText(TeamWork.toJson(TeamWork.Board(goal = "Sortir le site")))
            TeamWorkStore.init(dir)
            assertEquals("Sortir le site", TeamWorkStore.board.value.goal)
        } finally {
            TeamWorkStore.resetForTest()
            dir.deleteRecursively()
        }
    }
}
