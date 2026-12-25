package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF127 #4: the project is no longer fully re-hashed twice per turn; an unchanged file (same size and mtime, older
 * than the racy window) is not read again, and a same-size edit inside the racy window is still detected.
 * Reached by reflection so that on aecf7698 these tests fail red instead of not compiling.
 */
class Perf127DigestCacheTest {
    private val cls by lazy { Class.forName("com.jarves.mh.runtime.FileDigestCache") }
    private fun digest(f: File, now: Long, hasher: (File) -> String): String =
        cls.methods.first { it.name == "digest" && it.parameterCount == 3 }.invoke(null, f, now, hasher) as String
    private fun main(path: String): File = listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }
    private val dir = Files.createTempDirectory("perf127d").toFile()

    @Test
    fun anUnchangedOldFileIsHashedOnce() {
        var reads = 0
        val hasher = { f: File -> reads++; f.readText() }
        val f = File(dir, "a.kt").apply { writeText("v1"); setLastModified(System.currentTimeMillis() - 60_000) }
        val now = System.currentTimeMillis()
        assertEquals("v1", digest(f, now, hasher))
        assertEquals("v1", digest(f, now + 1_000, hasher))
        assertEquals(1, reads)
    }

    @Test
    fun aChangedSizeOrMtimeIsHashedAgain() {
        var reads = 0
        val hasher = { f: File -> reads++; f.readText() }
        val f = File(dir, "b.kt").apply { writeText("v1"); setLastModified(System.currentTimeMillis() - 60_000) }
        val now = System.currentTimeMillis()
        digest(f, now, hasher)
        f.writeText("v22"); f.setLastModified(System.currentTimeMillis() - 30_000)
        assertEquals("v22", digest(f, now, hasher))
        assertEquals(2, reads)
    }

    @Test
    fun aSameSizeEditInsideTheRacyWindowIsStillSeen() {
        val hasher = { f: File -> f.readText() }
        val t = System.currentTimeMillis()
        val f = File(dir, "c.kt").apply { writeText("aa"); setLastModified(t) }
        val first = digest(f, t + 500, hasher)
        f.writeText("bb"); f.setLastModified(t)
        val second = digest(f, t + 900, hasher)
        assertNotEquals(first, second)
        assertEquals("bb", second)
    }

    @Test
    fun theEnginesSnapshotsGoThroughTheCache() {
        listOf("WorkspaceCheckpoints.kt", "ClaudeRuntimeBridge.kt").forEach { name ->
            assertTrue(name, main("java/com/jarves/mh/runtime/$name").readText().contains("FileDigestCache.digest(it, ::digest)"))
        }
    }
}
