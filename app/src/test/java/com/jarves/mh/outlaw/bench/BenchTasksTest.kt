package com.jarves.mh.outlaw.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchTasksTest {
    private val assets = BenchAssets.dir(BenchTestKit.ASSETS)

    @Test fun fifteenTasksAsDesigned() {
        assertEquals(15, BenchTasks.ALL.size)
        assertEquals(15, BenchTasks.ALL.map { it.id }.toSet().size)
        assertEquals(setOf("py-traceback", "merge-conflict", "write-unit-test", "repo-question", "andon-ambiguous"), BenchTasks.HELD_OUT_IDS)
        assertEquals(10, BenchTasks.slice(BenchSlice.TRAIN).size)
        BenchTasks.ALL.forEach { t ->
            assertTrue("${t.id} has no repo", assets.list(t.repoDir).isNotEmpty())
            assertTrue("${t.id} has no check.sh", "${t.checkDir}/check.sh" in assets.list(t.checkDir))
            assertTrue("${t.id} has no check.py", "${t.checkDir}/check.py" in assets.list(t.checkDir))
            assertTrue("${t.id} needs python3 for its checker", "python3" in t.needs)
        }
    }

    @Test fun frozenManifestMatchesEveryAssetByteForByte() {
        val files = assets.list("").map { it.removePrefix("/") }.toSet()
        assertEquals("FROZEN must list exactly the bench assets (regenerate it when a person changes the bench)", files, BenchTasks.FROZEN.keys)
        BenchTasks.FROZEN.forEach { (rel, sha) -> assertEquals(rel, sha, BenchTasks.sha256(assets.bytes(rel))) }
        BenchTasks.ALL.forEach { assertEquals(emptyList<String>(), BenchTasks.tampered(assets, it.id)) }
        assertTrue(BenchTasks.BENCH_HASH.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun fixturesStaySmallAndSurviveAapt() {
        val total = BenchTasks.FROZEN.keys.sumOf { assets.bytes(it).size }
        assertTrue("fixtures are $total bytes (budget 300 kB)", total <= 300 * 1024)
        BenchTasks.FROZEN.keys.forEach { rel ->
            val parts = rel.split('/')
            assertTrue("$rel: aapt drops dot files", parts.none { it.startsWith(".") })
            assertTrue("$rel: aapt drops _ folders", parts.dropLast(1).none { it.startsWith("_") })
        }
    }

    @Test fun overlayPathsOnlyReachOutlawFiles() {
        listOf("OUTLAW.md", ".outlaw/vaccins.md", ".outlaw/skills/x.md", ".outlaw/rules/a.md").forEach { assertTrue(it, OverlayPaths.allowed(it)) }
        listOf("../check/check.py", "/etc/passwd", ".outlaw/../x", "src/main.py", "", ".outlaw//x", "a\\b").forEach {
            assertTrue(it, !OverlayPaths.allowed(it))
        }
    }
}
