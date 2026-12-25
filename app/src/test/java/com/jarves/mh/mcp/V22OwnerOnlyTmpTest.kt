package com.jarves.mh.mcp

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-mcp R3 (critic R2 NIT): each write of an owner-only config goes through its OWN temporary file, so two writers of the
 * same file (the agy file is written by the repository and by the bridge render) never delete or move each other's copy,
 * and a leftover at the old fixed name cannot block a write. Nothing temporary is left behind.
 */
class V22OwnerOnlyTmpTest {
    @Test fun concurrentWritersOfOneFileNeverTripOverEachOthersTemporaryCopy() {
        val dir = Files.createTempDirectory("v22tmp").toFile()
        try {
            val errors = Collections.synchronizedList(ArrayList<Throwable>())
            val start = CountDownLatch(1)
            val texts = (0 until 6).map { "{\"writer\": $it}\n" }
            val threads = texts.map { t ->
                thread {
                    start.await()
                    repeat(150) { runCatching { OwnerOnlyFiles.write(dir, "claude.json", t) }.onFailure { errors += it } }
                }
            }
            start.countDown(); threads.forEach { it.join() }
            assertEquals(errors.take(3).joinToString { it.toString() }, 0, errors.size)
            assertTrue(File(dir, "claude.json").readText() in texts)
            assertEquals(listOf("claude.json"), dir.list()!!.sorted())
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(File(dir, "claude.json").toPath())))
        } finally { dir.deleteRecursively() }
    }

    @Test fun aLeftoverAtTheOldFixedNameDoesNotBlockTheWrite() {
        val dir = Files.createTempDirectory("v22tmp").toFile()
        try {
            File(dir, ".claude.json.tmp/stuck").apply { parentFile!!.mkdirs(); writeText("x") }
            OwnerOnlyFiles.write(dir, "claude.json", "{}\n")
            assertEquals("{}\n", File(dir, "claude.json").readText())
        } finally { dir.deleteRecursively() }
    }
}
