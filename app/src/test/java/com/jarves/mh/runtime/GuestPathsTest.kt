package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 0.4.1: guest-side symlink resolution and healing (the « Étape 3 » / agy "incomplete" bug). */
class GuestPathsTest {
    @Test
    fun absoluteGuestLinksResolveInsideRootfs() = withRootfs { rootfs ->
        val node = coreBundleLayout(rootfs)
        // The 0.4.0 check: java.io.File follows the absolute link against the host root.
        assertFalse(File(rootfs, "usr/local/bin/node").exists())
        assertTrue(GuestPaths.exists(rootfs, "usr/local/bin/node"))
        assertTrue(GuestPaths.exists(rootfs, "/usr/local/bin/node"))
        assertTrue(GuestPaths.canExecute(rootfs, "usr/local/bin/node"))
        assertEquals(node.canonicalFile, GuestPaths.file(rootfs, "usr/local/bin/node").canonicalFile)
        assertTrue(GuestPaths.isFile(rootfs, "usr/local/bin/npm"))
        assertTrue(GuestPaths.file(rootfs, "usr/local/lib/nodejs/current").isDirectory)
    }

    @Test
    fun absoluteLinksNeverEscapeToTheHost() = withRootfs { rootfs ->
        link(rootfs, "etc/hostpasswd", "/etc/passwd")
        link(rootfs, "usr/bin/up", "../../../../../../../../etc/passwd")
        assertFalse(GuestPaths.exists(rootfs, "etc/hostpasswd"))
        assertFalse(GuestPaths.exists(rootfs, "usr/bin/up"))
        File(rootfs, "etc/passwd").writeText("guest")
        assertEquals("guest", GuestPaths.file(rootfs, "etc/hostpasswd").readText())
        assertEquals("guest", GuestPaths.file(rootfs, "usr/bin/up").readText())
    }

    @Test
    fun relativeAndDirectoryLinksResolveLikeTheGuest() = withRootfs { rootfs ->
        file(rootfs, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1", executable = true)
        link(rootfs, "usr/lib/ld-linux-aarch64.so.1", "aarch64-linux-gnu/ld-linux-aarch64.so.1")
        link(rootfs, "lib", "usr/lib")
        file(rootfs, "usr/bin/bash", executable = true)
        link(rootfs, "bin", "/usr/bin")
        assertTrue(GuestPaths.exists(rootfs, "lib/ld-linux-aarch64.so.1"))
        assertTrue(GuestPaths.canExecute(rootfs, "/bin/bash"))
        // ".." after a symlinked directory climbs from its target, as the kernel does: /bin/.. is /usr.
        assertTrue(GuestPaths.canExecute(rootfs, "/bin/../bin/bash"))
        assertFalse(GuestPaths.exists(rootfs, "/bin/../usr/bin/bash"))
        assertFalse(GuestPaths.exists(rootfs, "bin/missing"))
    }

    @Test
    fun linkLoopsAndDanglingLinksAreFalseNotHangs() = withRootfs { rootfs ->
        link(rootfs, "usr/local/bin/a", "/usr/local/bin/b")
        link(rootfs, "usr/local/bin/b", "a")
        link(rootfs, "usr/local/bin/self", "self")
        link(rootfs, "usr/local/bin/dangling", "/nowhere/node")
        assertFalse(GuestPaths.exists(rootfs, "usr/local/bin/a"))
        assertFalse(GuestPaths.exists(rootfs, "usr/local/bin/self"))
        assertFalse(GuestPaths.exists(rootfs, "usr/local/bin/dangling"))
    }

    @Test
    fun healingRewritesAbsoluteLinksToEquivalentRelativeOnes() = withRootfs { rootfs ->
        coreBundleLayout(rootfs)
        link(rootfs, "usr/local/bin/odd", "/usr/local/../local/lib/nodejs/current/bin/node")
        link(rootfs, "usr/bin/outside", "/usr/local/bin/node")
        val before = GuestPaths.file(rootfs, "usr/local/bin/node").canonicalFile

        assertEquals(5, GuestPaths.relativizeAbsoluteLinks(rootfs, "usr/local"))

        assertEquals("../lib/nodejs/current/bin/node", target(rootfs, "usr/local/bin/node"))
        assertEquals("../lib/nodejs/current/bin/npm", target(rootfs, "usr/local/bin/npm"))
        assertEquals("node-v24.19.0-linux-arm64", target(rootfs, "usr/local/lib/nodejs/current"))
        // Plain java.io.File now sees what the guest sees, with no resolver.
        assertTrue(File(rootfs, "usr/local/bin/node").canExecute())
        assertEquals(before, File(rootfs, "usr/local/bin/node").canonicalFile)
        // Non-normalised targets and links outside the healed tree are left alone.
        assertEquals("/usr/local/../local/lib/nodejs/current/bin/node", target(rootfs, "usr/local/bin/odd"))
        assertEquals("/usr/local/bin/node", target(rootfs, "usr/bin/outside"))
        assertTrue(GuestPaths.canExecute(rootfs, "usr/bin/outside"))
        // No temporary siblings left behind, and a second pass is a no-op.
        assertTrue(File(rootfs, "usr/local/bin").list()!!.none { it.endsWith(".outlaw-rel") })
        assertEquals(0, GuestPaths.relativizeAbsoluteLinks(rootfs, "usr/local"))
        assertEquals(0, GuestPaths.relativizeAbsoluteLinks(rootfs, "does/not/exist"))
    }

    @Test
    fun relativeTargetComputation() {
        val root = Paths.get("/r")
        assertEquals("../lib/x", GuestPaths.relativeTarget(root, Paths.get("/r/usr/local/bin/x"), "/usr/local/lib/x"))
        assertEquals("../../../etc/a", GuestPaths.relativeTarget(root, Paths.get("/r/usr/local/bin/a"), "/etc/a"))
        assertEquals("y", GuestPaths.relativeTarget(root, Paths.get("/r/d/x"), "/d/y"))
        assertEquals("d", GuestPaths.relativeTarget(root, Paths.get("/r/x"), "/d"))
        assertNull(GuestPaths.relativeTarget(root, Paths.get("/r/x"), "relative"))
        assertNull(GuestPaths.relativeTarget(root, Paths.get("/r/x"), "/a/../b"))
        assertNull(GuestPaths.relativeTarget(root, Paths.get("/r/x"), "/"))
    }

    @Test
    fun downloadRetriesAtLeastFiveTimesWithBackoff() {
        assertTrue(RuntimeInstaller.DOWNLOAD_ATTEMPTS >= 5)
        assertEquals(listOf(3, 6, 12, 24, 30, 30), (1..6).map(RuntimeInstaller::downloadBackoffSeconds))
    }

    /**
     * Proof against the REAL core bundle: run with OUTLAW_REAL_ROOTFS pointing at an
     * extracted copy of outlaw-core-arm64 (GNU tar keeps its absolute links as-is).
     */
    @Test
    fun realCoreBundleResolvesAndHeals() {
        val path = System.getenv("OUTLAW_REAL_ROOTFS")
        assumeTrue("OUTLAW_REAL_ROOTFS not set", !path.isNullOrBlank())
        val rootfs = File(path!!)
        val checks = listOf("usr/local/bin/node", "usr/local/bin/npm", "usr/local/bin/npx", "usr/bin/git", "usr/bin/bash", "usr/bin/env")
        val plainBefore = checks.associateWith { File(rootfs, it).exists() }
        println("REAL plain File.exists before heal: $plainBefore")
        assertFalse("bundle no longer carries the absolute node link", plainBefore.getValue("usr/local/bin/node"))
        checks.forEach { assertTrue("guest resolve $it", GuestPaths.exists(rootfs, it)) }
        assertTrue(GuestPaths.canExecute(rootfs, "usr/local/bin/node"))
        assertTrue(GuestPaths.exists(rootfs, "lib/ld-linux-aarch64.so.1"))
        val healed = GuestPaths.relativizeAbsoluteLinks(rootfs, "usr/local")
        println("REAL healed links under usr/local: $healed")
        assertTrue(healed >= 5)
        checks.forEach { assertTrue("plain $it after heal", File(rootfs, it).exists()) }
        assertTrue(File(rootfs, "usr/local/bin/node").canExecute())
        println("REAL usr/local/bin/node -> ${target(rootfs, "usr/local/bin/node")}")
        println("REAL usr/local/lib/nodejs/current -> ${target(rootfs, "usr/local/lib/nodejs/current")}")
    }

    private fun coreBundleLayout(rootfs: File): File {
        val home = "usr/local/lib/nodejs/node-v24.19.0-linux-arm64"
        val node = file(rootfs, "$home/bin/node", executable = true)
        file(rootfs, "$home/lib/node_modules/npm/bin/npm-cli.js", executable = true)
        link(rootfs, "$home/bin/npm", "../lib/node_modules/npm/bin/npm-cli.js")
        link(rootfs, "usr/local/lib/nodejs/current", "/$home")
        listOf("node", "npm", "npx", "corepack").forEach { link(rootfs, "usr/local/bin/$it", "/usr/local/lib/nodejs/current/bin/$it") }
        return node
    }

    private fun file(rootfs: File, path: String, executable: Boolean = false): File =
        File(rootfs, path).apply {
            parentFile!!.mkdirs()
            writeText("#!/bin/sh\n")
            if (executable) setExecutable(true)
        }

    private fun link(rootfs: File, path: String, target: String) {
        val link = File(rootfs, path)
        link.parentFile!!.mkdirs()
        Files.createSymbolicLink(link.toPath(), Paths.get(target))
    }

    private fun target(rootfs: File, path: String): String =
        Files.readSymbolicLink(File(rootfs, path).toPath()).toString()

    private fun withRootfs(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("guest-paths").toFile()
        try {
            block(File(dir, "ubuntu").apply { mkdirs() })
        } finally {
            dir.deleteRecursively()
        }
    }
}
