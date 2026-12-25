package com.jarves.mh.outlaw.herdr

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 1 (ORDERS_026: « Re-enable Herdr's sa propre copie du projet text only when wired »). Each agent now gets its
 * own copy of the project (a git worktree, [com.jarves.mh.outlaw.agents.AgentCopies]) from the app's agent runs, so the
 * Herdr row says it again — and only because the copy is really made somewhere in the app.
 */
class V026HerdrCopyPromiseTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun theCopyIsMadeByTheApp() {
        val callers = main.resolve("java").walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "AgentCopies.kt" }
            .filter { it.readText().contains("AgentCopies.create(") }.map { it.name }.toList()
        assertTrue("something in the app makes the copies: $callers", callers.isNotEmpty())
    }

    @Test fun theHerdrRowSaysEachAgentHasItsOwnCopy() {
        val promises = mapOf(
            "values" to "copy of the project", "values-fr" to "copie du projet", "values-es" to "copia del proyecto",
            "values-ru" to "копии проекта", "values-zh" to "项目副本", "values-ar" to "نسخته من المشروع", "values-hi" to "कॉपी",
        )
        promises.forEach { (dir, words) ->
            val line = main.resolve("res/$dir/strings_v025.xml").readLines().first { it.contains("name=\"v025_herdr_sub\"") }
            assertTrue("$dir: v025_herdr_sub says each agent has its own copy: $line", line.contains(words))
        }
    }
}
