package com.jarves.mh.runtime.mausbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ENG-M: install plan pins, the locked-down serve command line, and secrets never printed. */
class MausBotSpecTest {
    private val hex64 = Regex("^[0-9a-f]{64}$")

    @Test fun installPlanIsPinnedHttpsAndResumable() {
        val plan = MausBotPins.downloads
        assertEquals(listOf(MausBotPins.NODE_URL, MausBotPins.PACKAGE_URL), plan.map { it.url })
        plan.forEach {
            assertTrue(it.url, it.url.startsWith("https://nodejs.org/dist/v24.") || it.url.startsWith("https://registry.npmjs.org/openmausbot/-/"))
            assertTrue(it.sha256, hex64.matches(it.sha256))
            // Resume relies on a stable, versioned file name (the .part next to it is continued with a Range request).
            assertTrue(it.fileName.contains(MausBotPins.VERSION) || it.fileName.contains(MausBotPins.NODE_VERSION))
            assertFalse(it.fileName.contains("/"))
        }
        assertEquals("ce76ff384d053fa22e138cd8b8c9094bffabe62e902e9a8db427f88d2e35f39b", MausBotPins.PACKAGE_SHA256)
        assertEquals("b7e7991d5407815adfa74a2a9cd4db683552c8ce32ff4a295c22e972849c3f5d", MausBotPins.NODE_SHA256)
        assertTrue(MausBotPins.PACKAGE_URL.endsWith("openmausbot-0.1.144.tgz"))
        assertTrue(MausBotPins.NODE_ARCHIVE_ENTRY.startsWith("node-v24.22.0-linux-arm64/"))
        // Size shown before the download matches the plan (± 15 %).
        val mb = plan.sumOf { it.bytes } / 1_000_000.0
        assertTrue("$mb", mb in MausBotPins.DOWNLOAD_MB_APPROX * 0.85..MausBotPins.DOWNLOAD_MB_APPROX * 1.15)
    }

    @Test fun serveIsLoopbackServiceTrustWithOwnerTokenOnStdinOnly() {
        val spec = MausBotServeSpec.create()
        assertEquals(listOf(MausBotPins.NODE_GUEST_PATH, MausBotPins.SERVER_GUEST_ENTRY), spec.command)
        assertEquals("8799", spec.environment["OMB_PORT"])
        assertEquals("service", spec.environment["OMB_LOOPBACK_TRUST"])
        assertEquals("1", spec.environment["OMB_CLI_OWNER_STDIN"])
        assertEquals("127.0.0.1", MausBotPins.HOST)
        assertTrue(MausBotServeSpec.isLockedDown(spec))
        // No secret-looking value anywhere a process listing or a log could show.
        (spec.command + spec.environment.values).forEach { assertFalse(it, MausBotSecrets.isOwnerToken(it)) }
        assertFalse(spec.environment.keys.any { it.contains("TOKEN") || it.contains("SECRET") || it.contains("KEY") })
    }

    @Test fun anyOpenOwnerModeIsRefused() {
        val ok = MausBotServeSpec.create()
        listOf(
            ok.copy(environment = ok.environment + ("OMB_LOOPBACK_TRUST" to "owner")),
            ok.copy(environment = ok.environment - "OMB_LOOPBACK_TRUST"),
            ok.copy(environment = ok.environment - "OMB_CLI_OWNER_STDIN"),
            ok.copy(environment = ok.environment + ("OMB_PUBLIC_URL" to "https://x.example")),
            ok.copy(environment = ok.environment + ("OMB_LOCAL_BROWSER_TRUST" to "1")),
            ok.copy(command = ok.command + "--no-pair"),
            ok.copy(command = ok.command + "--tunnel"),
        ).forEach { assertFalse(it.toString(), MausBotServeSpec.isLockedDown(it)) }
    }

    @Test fun pairingLinkAndSecretsNeverPrinted() {
        val code = "AB12-CD34-EF56"
        val url = MausBotSecrets.pairUrl(code)
        assertEquals("http://127.0.0.1:8799/pair#code=AB12-CD34-EF56", url)
        val state = MausBotServerState(MausBotStatus.RUNNING, "http://127.0.0.1:8799/", url)
        assertFalse(state.toString().contains(code))
        assertNull(state.withoutPairing().pairUrl)
        val owner = "A".repeat(43)
        assertTrue(MausBotSecrets.isOwnerToken(owner))
        val log = "boot $owner pair $url session omb_sess_abcDEF123_- done"
        val shown = MausBotSecrets.redact(log, owner, code)
        listOf(owner, code, "omb_sess_abcDEF123").forEach { assertFalse(shown, shown.contains(it)) }
        assertFalse(MausBotSecrets.isPairingCode("bad code\n"))
        assertTrue(runCatching { MausBotSecrets.pairUrl("x&y") }.isFailure)
    }

    @Test fun npmArchivePathsStayInsideThePackage() {
        assertEquals("dist-server/index.js", MausBotArchive.relativePath("package/dist-server/index.js"))
        assertNull(MausBotArchive.relativePath("other/x.js"))
        assertNull(MausBotArchive.relativePath("package/../etc/passwd"))
        assertNull(MausBotArchive.relativePath("package//abs"))
        assertNull(MausBotArchive.relativePath("package/"))
    }
}
