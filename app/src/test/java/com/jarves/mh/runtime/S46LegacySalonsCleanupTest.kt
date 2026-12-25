package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 4.6 (Salons removed): what beta 4.5's Salons left is swept once, links are never followed, nothing else is touched. */
class S46LegacySalonsCleanupTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theSalonsLeftoversGoAndNothingElse() {
        val files = tmp.newFolder("files"); val cache = tmp.newFolder("cache"); val rootfs = tmp.newFolder("rootfs")
        val outside = tmp.newFolder("projects").resolve("keep.txt").apply { writeText("mine") }
        File(files, "salons/logs").mkdirs(); File(files, "salons/keys").writeText("secret")
        File(files, "outlaw-agents").mkdirs(); File(files, "outlaw-agents/a.json").writeText("{}")
        File(cache, "salons-log").mkdirs(); File(cache, "salons-log/outlaw-salons-log.txt").writeText("log")
        File(rootfs, "opt/outlaw/salons/bin").mkdirs()
        File(rootfs, "opt/outlaw/salons/pkg/usr/bin").mkdirs(); File(rootfs, "opt/outlaw/salons/pkg/usr/bin/redis-check-rdb").writeText("bin")
        Files.createSymbolicLink(File(rootfs, "opt/outlaw/salons/bin/redis-server").toPath(), File("../pkg/usr/bin/redis-check-rdb").toPath())
        // a link out of the Salons tree: removed as a link, its target survives
        Files.createSymbolicLink(File(rootfs, "opt/outlaw/salons/bin/projects").toPath(), outside.parentFile.toPath())
        File(rootfs, "var/lib/outlaw-salons/pg").mkdirs(); File(rootfs, "var/lib/outlaw-salons/pg/PG_VERSION").writeText("16")
        File(rootfs, "run/salons").mkdirs()
        File(rootfs, ".outlaw-salons-version").writeText("1")
        File(rootfs, "usr/bin").mkdirs(); File(rootfs, "usr/bin/git").writeText("git")
        File(rootfs, "opt/outlaw/other").mkdirs()

        val removed = LegacySalonsCleanup.sweep(files, cache, rootfs)

        assertEquals(6, removed.size)
        listOf(File(files, "salons"), File(cache, "salons-log"), File(rootfs, "opt/outlaw/salons"), File(rootfs, "var/lib/outlaw-salons"),
            File(rootfs, "run/salons"), File(rootfs, ".outlaw-salons-version")).forEach { assertFalse("$it gone", it.exists()) }
        assertEquals("mine", outside.readText())
        assertTrue(File(rootfs, "usr/bin/git").isFile)
        assertTrue(File(rootfs, "opt/outlaw/other").isDirectory)
        assertTrue(File(files, "outlaw-agents/a.json").isFile)
        // a second start finds nothing to do
        assertEquals(emptyList<java.io.File>(), LegacySalonsCleanup.leftovers(files, cache, rootfs))
        assertEquals(emptyList<String>(), LegacySalonsCleanup.sweep(files, cache, rootfs))
    }

    @Test fun noRuntimeInstalledStillCleansTheAppFiles() {
        val files = tmp.newFolder("f2"); val cache = tmp.newFolder("c2")
        File(files, "salons").mkdirs()
        assertEquals(1, LegacySalonsCleanup.sweep(files, cache, null).size)
        assertFalse(File(files, "salons").exists())
    }
}
