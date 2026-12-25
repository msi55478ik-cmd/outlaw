package com.jarves.mh.outlaw.herdr

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 0.2.5 release check: the Herdr row promises only what is wired. One worktree per agent (Herdr.worktreeCreate) is a
 * building block not yet called anywhere (root steer 7, deferred to 0.2.6), so the subtitle must not promise
 * « sa propre copie du projet » until something calls it. 0.2.6: the copies are made with git itself
 * ([com.jarves.mh.outlaw.agents.AgentCopies.create]), which counts as wired.
 */
class V025HerdrPromiseTest {
    @Test fun subtitleDoesNotPromiseAWorktreeUntilOneIsMade() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val wired = main.resolve("java").walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "Herdr.kt" }
            .any { it.readText().let { t -> t.contains("worktreeCreate(") || t.contains("AgentCopies.create(") } }
        if (wired) return
        val promises = mapOf(
            "values" to "copy of the project", "values-fr" to "copie du projet", "values-es" to "copia del proyecto",
            "values-ru" to "копии проекта", "values-zh" to "项目副本", "values-ar" to "نسخته من المشروع", "values-hi" to "कॉपी",
        )
        promises.forEach { (dir, words) ->
            val line = main.resolve("res/$dir/strings_v025.xml").readLines().first { it.contains("name=\"v025_herdr_sub\"") }
            assertFalse("$dir: v025_herdr_sub promises a per-agent copy that is not wired: $line", line.contains(words))
        }
    }
}
