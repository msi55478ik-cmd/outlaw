package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ARCH-H (RV-125b #4): OwnedRequests was keyed on the canonical path (I/O on every poll, and the guest can re-point
 * an ancestor so the app's own copy is no longer found), and past 4096 entries it cleared everything, live requests
 * included. Real store, real files. Old public API only: RED on b71660fc.
 */
class ArchHOwnedKeyTest {
    private val tmp: File = Files.createTempDirectory("archh-owned").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun theAppsCopyIsStillFoundAfterTheGuestRepointsTheFolder() {
        val dir = File(tmp, "home/.outlaw/approvals").apply { mkdirs() }
        OwnedRequests.register(dir, "demo__n1-1-c1", "{\"own\":1}")
        try {
            // A guest process replaces ~/.outlaw with a link elsewhere: the canonical path changes, the app's path does not.
            val outlaw = File(tmp, "home/.outlaw")
            File(tmp, "elsewhere/approvals").mkdirs()
            outlaw.deleteRecursively()
            Files.createSymbolicLink(outlaw.toPath(), File(tmp, "elsewhere").toPath())
            assertEquals("{\"own\":1}", OwnedRequests.body(dir, "demo__n1-1-c1"))
        } finally { OwnedRequests.forget(dir, "demo__n1-1-c1") }
    }

    @Test fun aFullLedgerKeepsTheRecentLiveRequests() {
        val dir = File(tmp, "approvals").apply { mkdirs() }
        try {
            repeat(4100) { OwnedRequests.register(dir, "demo__n$it", "b$it") }
            assertEquals("the newest live request survives the cap", "b4099", OwnedRequests.body(dir, "demo__n4099"))
            assertEquals("b4000", OwnedRequests.body(dir, "demo__n4000"))
        } finally { repeat(4100) { OwnedRequests.forget(dir, "demo__n$it") } }
    }
}
