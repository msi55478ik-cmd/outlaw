package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** AGY2: the guest's loopback name files, and agy's reason on the sign-in error card. */
class GuestHostsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rootfs(hosts: String?, nsswitch: String? = "hosts:          files dns\n"): File =
        tmp.newFolder().also { root ->
            File(root, "etc").mkdirs()
            hosts?.let { File(root, "etc/hosts").writeText(it) }
            nsswitch?.let { File(root, "etc/nsswitch.conf").writeText(it) }
        }

    @Test fun nobleCoreEmptyHostsIsNotLocalUntilEnsured() {
        val root = rootfs(hosts = "")
        assertFalse(GuestHosts.resolvesLocalhostLocally(root))
        assertEquals(listOf("etc/hosts"), GuestHosts.ensure(root))
        assertTrue(GuestHosts.resolvesLocalhostLocally(root))
        assertTrue(File(root, "etc/hosts").readText().startsWith("127.0.0.1\tlocalhost\n::1\tlocalhost"))
        assertEquals(emptyList<String>(), GuestHosts.ensure(root))
    }

    @Test fun focalStyleHostsIsLeftAlone() {
        val text = "127.0.0.1 localhost\n::1 ip6-localhost ip6-loopback\n"
        val root = rootfs(hosts = text)
        assertEquals(emptyList<String>(), GuestHosts.ensure(root))
        assertEquals(text, File(root, "etc/hosts").readText())
    }

    @Test fun commentedOrIpv6OnlyLocalhostIsRepairedAndOtherLinesKept() {
        assertTrue(GuestHosts.repairedHosts("# 127.0.0.1 localhost\n")!!.startsWith("127.0.0.1\tlocalhost"))
        val fixed = GuestHosts.repairedHosts("::1 localhost\n10.0.2.2 devhost\n")!!
        assertTrue(fixed.startsWith("127.0.0.1\tlocalhost"))
        assertTrue(fixed.contains("10.0.2.2 devhost"))
        assertNull(GuestHosts.repairedHosts("127.0.1.1 box localhost\n"))
    }

    @Test fun symlinkedHostsIsReplacedByARegularFile() {
        val root = rootfs(hosts = null)
        Files.createSymbolicLink(File(root, "etc/hosts").toPath(), File("/nonexistent/hosts").toPath())
        GuestHosts.ensure(root)
        assertFalse(Files.isSymbolicLink(File(root, "etc/hosts").toPath()))
        assertTrue(GuestHosts.resolvesLocalhostLocally(root))
    }

    @Test fun nsswitchConsultsFilesFirst() {
        assertNull(GuestHosts.repairedNsswitch("passwd: files\nhosts:          files dns\n"))
        assertEquals("hosts:          files dns\n", GuestHosts.repairedNsswitch(null))
        assertEquals("passwd: files\nhosts:          files dns", GuestHosts.repairedNsswitch("passwd: files\nhosts: dns files"))
        assertTrue(GuestHosts.repairedNsswitch("passwd: files\n")!!.endsWith("hosts:          files dns\n"))
        val root = rootfs(hosts = "127.0.0.1 localhost\n", nsswitch = "hosts: dns\n")
        assertEquals(listOf("etc/nsswitch.conf"), GuestHosts.ensure(root))
        assertTrue(GuestHosts.resolvesLocalhostLocally(root))
    }

    @Test fun errorCardCarriesAgysReasonFromGuestsPhone() {
        // Guest's RC1 journal, 2026-10-16 22:38:21Z, screen tail as agy printed it.
        val screen = "\n Failed to start: listen tcp: lookup localhost on 8.8.8.8:53: no such host\n\n"
        val base = "La connexion Antigravity s'est fermée avant de fournir une URL d'autorisation (code 1)."
        assertEquals("Failed to start: listen tcp: lookup localhost on 8.8.8.8:53: no such host", agyClosedEarlyDetail(screen))
        assertEquals(base + "\nFailed to start: listen tcp: lookup localhost on 8.8.8.8:53: no such host", agyClosedEarlyMessage(base, screen))
        assertEquals(base, agyClosedEarlyMessage(base, "Antigravity CLI\nloading…\n"))
        assertTrue(cardMessage(agyClosedEarlyMessage(base, screen)).endsWith("no such host"))
    }

    @Test fun aVerificationUrlOnTheCardIsNeverCut() {
        val url = "https://accounts.google.com/signin/continue?" + "x".repeat(600)
        val detail = agyClosedEarlyDetail("Error: verify your account at $url\n")!!
        assertTrue(detail.endsWith(url))
        assertTrue(cardMessage("base\n$detail").endsWith(url))
        assertEquals(220, agyClosedEarlyDetail("error: " + "y".repeat(500))!!.length)
    }
}
