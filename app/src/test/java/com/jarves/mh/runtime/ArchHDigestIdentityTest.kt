package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * RV-127 S4: the real FileDigestCache with the real SHA-256 used by the checkpoints. A same-size rewrite that puts
 * the old mtime back (in place, as touch -r / tar x do, and by rename, as cp -p / unzip / rsync do) is hashed again;
 * an untouched file still comes from the cache; entries of deleted files are dropped without waiting for 50 000.
 */
class ArchHDigestIdentityTest {
    private lateinit var dir: File
    private var reads = 0
    private val hasher: (File) -> String = { f ->
        reads++
        java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    }

    @Before fun setUp() { FileDigestCache.clear(); dir = Files.createTempDirectory("archh-digest").toFile() }
    @After fun tearDown() { FileDigestCache.clear(); dir.deleteRecursively() }

    private val old = System.currentTimeMillis() - 60_000

    @Test
    fun aSameSizeRewriteWithTheOldMtimePutBackIsSeen() {
        val f = File(dir, "Main.kt").apply { writeText("val a = 1"); setLastModified(old) }
        val first = FileDigestCache.digest(f, hasher)
        assertEquals(first, FileDigestCache.digest(f, hasher))
        assertEquals("an untouched file comes from the cache", 1, reads)

        Thread.sleep(20) // a distinct ctime tick on coarse filesystems; not a timing assertion
        f.writeText("val b = 2"); f.setLastModified(old) // touch -r / tar x: same size, same mtime, new ctime
        val inPlace = FileDigestCache.digest(f, hasher)
        assertNotEquals("in-place rewrite missed", first, inPlace)

        val tmp = File(dir, "Main.kt.tmp").apply { writeText("val c = 3"); setLastModified(old) }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) // cp -p / unzip / rsync
        f.setLastModified(old)
        val renamed = FileDigestCache.digest(f, hasher)
        assertNotEquals("rewrite by rename missed", inPlace, renamed)
        assertEquals(hasher(f), renamed)
    }

    @Test
    fun deletedFilesAreDroppedFromTheCache() {
        val gone = (0 until 50).map { File(dir, "gone$it.txt").apply { writeText("x$it"); setLastModified(old) } }
        gone.forEach { FileDigestCache.digest(it, hasher) }
        gone.forEach { it.delete() }
        (0 until FileDigestCache.PRUNE_EVERY).forEach { i ->
            FileDigestCache.digest(File(dir, "keep$i.txt").apply { writeText("k$i"); setLastModified(old) }, hasher)
        }
        assertTrue("size ${FileDigestCache.size()}", FileDigestCache.size() <= FileDigestCache.PRUNE_EVERY)
    }
}
