package com.jarves.mh.runtime.codync

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** ENG-C: pinned release, sha mismatch refuses, loopback-only launch line, token never printed. */
class CodyncSpecTest {
    @Test fun pinnedReleaseAndSha() {
        assertEquals("2.20.0", CodyncPins.VERSION)
        assertEquals("fd640150f4d28990d42b904c65854946ed46adebbfb3cec88719f00f59401a6e", CodyncPins.ARCHIVE_SHA256)
        assertEquals(29_208_168L, CodyncPins.ARCHIVE_BYTES)
        assertTrue(CodyncPins.ARCHIVE_URL.startsWith("https://github.com/leepokai/Codync/releases/download/${CodyncPins.TAG}/"))
        assertTrue(CodyncPins.ARCHIVE_FILE.contains(CodyncPins.VERSION))
    }

    @Test fun shaMismatchRefusesInstall() {
        CodyncArchive.requirePinned(CodyncPins.ARCHIVE_SHA256.uppercase())
        try {
            CodyncArchive.requirePinned("0".repeat(64)); fail("mismatch accepted")
        } catch (_: CodyncShaMismatch) { }
        try {
            CodyncArchive.requirePinned(""); fail("empty accepted")
        } catch (_: CodyncShaMismatch) { }
        val f = File.createTempFile("codync", ".tgz").apply { writeText("not codync"); deleteOnExit() }
        try {
            CodyncArchive.requirePinned(CodyncArchive.sha256(f)); fail("wrong file accepted")
        } catch (_: CodyncShaMismatch) { }
    }

    @Test fun onlyBinaryAndLicenseAreExtracted() {
        assertEquals("codync-host", CodyncArchive.keep("codync-host-linux-arm64/codync-host"))
        assertEquals("LICENSE", CodyncArchive.keep("./codync-host-linux-arm64/LICENSE"))
        assertNull(CodyncArchive.keep("codync-host-linux-arm64/cua-driver"))
        assertNull(CodyncArchive.keep("codync-host-linux-arm64/codync-screen"))
        assertNull(CodyncArchive.keep("../codync-host"))
        assertNull(CodyncArchive.keep("/opt/codync/codync-host"))
    }

    @Test fun launchIsLoopbackOnly() {
        val cmd = CodyncLaunch.command()
        assertTrue(cmd, cmd.contains("${CodyncPins.BINARY_GUEST_PATH} serve --bind 127.0.0.1 --port 19222"))
        assertTrue(cmd, cmd.contains("${CodyncPins.BINARY_GUEST_PATH} tui --port 19222"))
        assertFalse(cmd.contains("0.0.0.0"))
        assertFalse(cmd.contains("--token"))
        assertTrue(CodyncLaunch.isLoopbackOnly(cmd))
        // The host must be up before the TUI sends its token anywhere.
        assertTrue(cmd.indexOf("kill -0") in 0 until cmd.indexOf(" tui "))
    }

    @Test fun hostCannotOutliveItsTerminal() {
        // IH24 (ENG-C RV SHOULD-1): an interrupt / hang-up / exit stops the host; the trap is armed before the TUI starts,
        // the explicit kill still follows the TUI, and the trap is cleared afterwards.
        val cmd = CodyncLaunch.command()
        val trap = cmd.indexOf("trap 'kill \$CODYNC_PID 2>/dev/null' EXIT INT TERM HUP")
        val serve = cmd.indexOf(" serve --bind ")
        val tui = cmd.indexOf(" tui ")
        assertTrue(cmd, trap > serve && serve >= 0)
        assertTrue(cmd, trap < cmd.indexOf("kill -0") && trap < tui)
        assertTrue(cmd, cmd.indexOf("kill \$CODYNC_PID", tui) > tui)
        assertTrue(cmd, cmd.lastIndexOf("trap - EXIT INT TERM HUP") > cmd.indexOf("kill \$CODYNC_PID", tui))
        assertTrue(CodyncLaunch.isLoopbackOnly(cmd))
    }

    @Test fun anythingElseIsRefused() {
        val bin = CodyncPins.BINARY_GUEST_PATH
        assertFalse(CodyncLaunch.isLoopbackOnly("$bin serve --port 19222"))
        assertFalse(CodyncLaunch.isLoopbackOnly("$bin serve --bind 0.0.0.0 --port 19222"))
        assertFalse(CodyncLaunch.isLoopbackOnly("$bin serve --bind :: --port 19222"))
        assertFalse(CodyncLaunch.isLoopbackOnly("$bin; $bin tui --port 19222"))
        assertFalse(CodyncLaunch.isLoopbackOnly("$bin serve --bind 127.0.0.1 --port 1 ; $bin tui --token abc --port 1"))
        assertFalse(CodyncLaunch.isLoopbackOnly("$bin tui --port 19222"))
        assertFalse(CodyncLaunch.isLoopbackOnly("CODYNC_TOKEN=x $bin serve --bind 127.0.0.1 --port 19222 & $bin tui --port 19222"))
    }

    @Test fun codyncTerminalOutputIsRedactedBeforeItIsKept() {
        // IH24 (ENG-C RV SHOULD-2): the project terminal history keeps a Codync launch's output redacted …
        val token = "cdy_9fJ2kQ7xLmP4sT8vW1zR6yB3nC5hD0aE"
        val tuiOut = "connecting 127.0.0.1:19222\nAuthorization: Bearer $token\n{\"token\": \"$token\"}\nbye"
        val kept = CodyncSecrets.forTranscript(CodyncLaunch.command(), tuiOut)
        assertFalse(kept, kept.contains(token))
        assertTrue(kept, kept.contains("connecting 127.0.0.1:19222") && kept.endsWith("bye"))
        // … and leaves every other command's output byte-for-byte unchanged (other engines' transcripts do not change).
        assertEquals(tuiOut, CodyncSecrets.forTranscript("npm test", tuiOut))
        assertEquals("", CodyncSecrets.forTranscript(CodyncLaunch.command(), ""))
    }

    @Test fun tokenNeverPrinted() {
        val token = "cdy_9fJ2kQ7xLmP4sT8vW1zR6yB3nC5hD0aE"
        val log = "GET /api/list Authorization: Bearer $token\n{\"token\": \"$token\"}\ntoken=$token ok"
        val out = CodyncSecrets.redact(log, token)
        assertFalse(out, out.contains(token))
        assertFalse(CodyncSecrets.redact("Authorization: bearer abcdefghijkl").contains("abcdefghijkl"))
        assertFalse(CodyncSecrets.redact("token=abcdefghijkl").contains("abcdefghijkl"))
        assertFalse(CodyncLaunch.command().contains(token))
        assertEquals("rien à masquer", CodyncSecrets.redact("rien à masquer"))
    }
}
