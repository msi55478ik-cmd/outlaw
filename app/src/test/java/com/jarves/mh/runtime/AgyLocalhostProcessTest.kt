package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AGY2 (RC1 phone bug): Outlaw's Noble core (outlaw-core-arm64-2026.10.1) ships an EMPTY /etc/hosts, so agy 1.3.4's
 * login died with « Failed to start: listen tcp: lookup localhost on 8.8.8.8:53: no such host » (code 1).
 * Drives the real RuntimeInstaller.process() (the path every agy sign-in and engine run takes) on a rootfs laid out
 * like that core, on an EXISTING install, and checks the guest answers "localhost" from its own files before the spawn.
 * Compiles and FAILS on cfb96b4 (nothing ever wrote /etc/hosts).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgyLocalhostProcessTest {
    private val nobleNsswitch = "passwd:         files\ngroup:          files\nhosts:          files dns\nnetworks:       files\n"

    private fun nobleRootfs(hosts: String?): File {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val root = File(context.filesDir, "runtime/ubuntu").apply { deleteRecursively(); mkdirs() }
        listOf("usr/bin", "usr/lib", "usr/sbin", "etc", "root").forEach { File(root, it).mkdirs() }
        listOf("usr/bin/env", "usr/bin/bash", "usr/lib/ld-linux-aarch64.so.1").forEach {
            File(root, it).apply { writeText("#!stub\n"); setExecutable(true) }
        }
        mapOf("bin" to "usr/bin", "lib" to "usr/lib", "sbin" to "usr/sbin").forEach { (name, target) ->
            Files.createSymbolicLink(File(root, name).toPath(), File(target).toPath())
        }
        if (hosts != null) File(root, "etc/hosts").writeText(hosts)
        File(root, "etc/nsswitch.conf").writeText(nobleNsswitch)
        File(root, "etc/resolv.conf").writeText("nameserver 196.201.90.68\nnameserver 8.8.8.8\n")
        return root
    }

    private fun spawnAgyLogin(root: File) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val workspace = File(context.filesDir, "workspaces/antigravity-auth").apply { mkdirs() }
        // The native spawn cannot run on the JVM; everything before it (the rootfs preparation) is real.
        runCatching {
            RuntimeInstaller(context).process(
                File(context.filesDir, "no-proot"), root, workspace,
                mapOf("SSH_CONNECTION" to "127.0.0.1 1 127.0.0.1 1"), listOf(RuntimeInstaller.AGY_GUEST_PATH),
                guestWorkspacePath = "/workspace/antigravity-auth", emulateHardLinks = false,
                outputFile = File(context.cacheDir, "agy2-auth.log"), pseudoTerminal = true,
            )
        }
    }

    private fun localhostLine(root: File): Boolean = File(root, "etc/hosts").takeIf { it.isFile }?.readLines().orEmpty()
        .map { it.substringBefore('#').trim().split(Regex("\\s+")) }
        .any { it.size >= 2 && it[0] == "127.0.0.1" && "localhost" in it.drop(1) }

    @Test
    fun emptyHostsOfTheNobleCoreIsRepairedBeforeAgyStarts() {
        val root = nobleRootfs(hosts = "")
        spawnAgyLogin(root)
        assertTrue("guest /etc/hosts must map localhost to 127.0.0.1 before agy runs: '" +
            File(root, "etc/hosts").readText() + "'", localhostLine(root))
    }

    @Test
    fun missingHostsIsWrittenAndOtherEntriesAreKept() {
        val missing = nobleRootfs(hosts = null)
        spawnAgyLogin(missing)
        assertTrue(localhostLine(missing))
        val custom = nobleRootfs(hosts = "10.0.2.2\tdevhost\n")
        spawnAgyLogin(custom)
        assertTrue(localhostLine(custom))
        assertTrue(File(custom, "etc/hosts").readText().contains("10.0.2.2\tdevhost"))
    }
}
