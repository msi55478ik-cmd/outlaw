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

/** SEC-P5 ride-along: the five RV-AGY2 SHOULDs (P6), each red on 1.2.4. */
class GuestHostsRvAgy2Test {
    @get:Rule val tmp = TemporaryFolder()

    private fun rootfs(hosts: String?, nsswitch: String? = "hosts:          files dns\n"): File =
        tmp.newFolder().also { root ->
            File(root, "etc").mkdirs()
            hosts?.let { File(root, "etc/hosts").writeText(it) }
            nsswitch?.let { File(root, "etc/nsswitch.conf").writeText(it) }
        }

    // S1: the temp file is unique per write; a fixed name another writer holds (here a directory) cannot break or race the repair.
    @Test fun s1RepairDoesNotDependOnAFixedTempName() {
        val root = rootfs(hosts = "")
        File(root, "etc/hosts.outlaw-tmp").mkdirs()
        assertEquals(listOf("etc/hosts"), GuestHosts.ensure(root))
        assertTrue(GuestHosts.resolvesLocalhostLocally(root))
        assertTrue(Files.isRegularFile(File(root, "etc/hosts").toPath()))
        assertEquals(setOf("hosts", "hosts.outlaw-tmp", "nsswitch.conf"), File(root, "etc").list()!!.toSet())
    }

    // S2: an absolute guest symlink is never followed on the HOST; a link to a host file that maps localhost is still repaired.
    @Test fun s2SymlinkToAHostFileIsRepairedNotTrusted() {
        val host = tmp.newFile("host-hosts").apply { writeText("127.0.0.1 localhost\n") }
        val root = rootfs(hosts = null)
        Files.createSymbolicLink(File(root, "etc/hosts").toPath(), host.toPath())
        assertFalse(GuestHosts.resolvesLocalhostLocally(root))
        assertEquals(listOf("etc/hosts"), GuestHosts.ensure(root))
        assertFalse(Files.isSymbolicLink(File(root, "etc/hosts").toPath()))
        assertTrue(GuestHosts.resolvesLocalhostLocally(root))
        assertEquals("127.0.0.1 localhost\n", host.readText())
    }

    // S3: the strongest hint wins over a later generic « error » line.
    @Test fun s3StrongestHintWinsOverALaterGenericError() {
        val screen = "Failed to start: listen tcp: lookup localhost on 8.8.8.8:53: no such host\nerror sending telemetry: offline\n"
        assertEquals("Failed to start: listen tcp: lookup localhost on 8.8.8.8:53: no such host", agyClosedEarlyDetail(screen))
        assertEquals("panic: runtime error", agyClosedEarlyDetail("panic: runtime error\nerror: retry later\n"))
        assertEquals("error: retry later", agyClosedEarlyDetail("starting\nerror: retry later\n"))
    }

    // S4: a URL never makes the card unbounded: the URL stays whole, the text around it is capped.
    @Test fun s4CardWithAUrlIsStillBounded() {
        val url = "https://accounts.google.com/signin/continue?x=" + "a".repeat(300)
        val msg = "x".repeat(5000) + "\nverify at " + url + " then retry\n" + "z".repeat(5000)
        val card = cardMessage(msg)
        assertTrue(card.contains(url))
        assertTrue("${card.length}", card.length <= 420 + url.length)
        assertTrue(card.contains("verify at "))
        assertEquals("base\nverify at $url", cardMessage("base\nverify at $url"))
        assertEquals("short", cardMessage("short"))
    }

    // S5: action tokens [..] are not sources; « files first » is judged on sources and an action never moves to another source.
    @Test fun s5ActionTokensAreNotSources() {
        assertNull(GuestHosts.repairedNsswitch("hosts: [NOTFOUND=return] files\n"))
        assertNull(GuestHosts.repairedNsswitch("hosts: files [NOTFOUND=return] dns\n"))
        assertEquals("hosts:          files dns myhostname", GuestHosts.repairedNsswitch("hosts: dns files [NOTFOUND=return] myhostname"))
        assertEquals("hosts:          files mdns4_minimal [NOTFOUND=return] dns", GuestHosts.repairedNsswitch("hosts: mdns4_minimal [NOTFOUND=return] dns"))
    }
}
