package com.jarves.mh.runtime.acp

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** L6: the app's file-tail transport (stdout+stderr merged into one growing file) and the login-output parser. */
class AcpTransportAndLoginTest {
    private val tmp: File = Files.createTempDirectory("acp-tail").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun tailReadsLinesAsTheFileGrowsAndEndsWhenTheProcessIsGone() {
        val out = File(tmp, "out.log").apply { writeText("") }
        var alive = true
        val stdin = ByteArrayOutputStream()
        val t = AcpFileTailTransport(out, stdin, isAlive = { alive }, pollMs = 5L)
        val writer = Thread {
            out.appendText("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}\nhalf")
            Thread.sleep(50)
            out.appendText(" a line é\nlast-without-newline")
            Thread.sleep(50)
            alive = false
        }.apply { start() }
        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}", t.readLine())
        assertEquals("half a line é", t.readLine())
        assertEquals("last-without-newline", t.readLine())
        assertNull(t.readLine())
        writer.join()
        t.writeLine("{}")
        assertEquals("{}\n", stdin.toString("UTF-8"))
    }

    @Test fun loginOutputGivesTheUrlAndTheDeviceCode() {
        val copilot = "\u001B[1mTo authenticate, visit https://github.com/login/device and enter code ABCD-1234.\u001B[0m"
        assertEquals(AcpLoginPrompt("https://github.com/login/device", "ABCD-1234"), AcpLoginOutput.parse(copilot))
        val cursor = "Open this URL to log in: https://cursor.com/loginDeepControl?challenge=x_y&uuid=1\nWaiting…"
        assertEquals(AcpLoginPrompt("https://cursor.com/loginDeepControl?challenge=x_y&uuid=1", null), AcpLoginOutput.parse(cursor))
        assertEquals(AcpLoginPrompt(null, null), AcpLoginOutput.parse("nothing here"))
    }

    @Test fun profilesNeverLaunchWithAutoApproveFlags() {
        for (p in AcpEngines.all) {
            val cmd = p.launch.joinToString(" ")
            for (bad in listOf("--allow-all-tools", "--yolo", "--allow-all", "--force", "-f ")) {
                assertFalse("${p.engineId} launches with $bad", bad in "$cmd ")
            }
        }
        assertEquals(
            listOf("/root/.local/share/cursor-agent/versions/${AcpEngines.CURSOR_VERSION}/cursor-agent", "acp"),
            AcpEngines.CURSOR.launch,
        )
        assertEquals(listOf("/opt/outlaw/copilot/${AcpEngines.COPILOT_VERSION}/copilot", "--acp", "--stdio", "--no-auto-update"), AcpEngines.COPILOT.launch)
        // Approve-everything switches are pinned off in the launch environment, whatever the phone's env says.
        assertEquals("false", AcpEngines.COPILOT.environment["COPILOT_ALLOW_ALL"])
        assertEquals("false", AcpEngines.COPILOT.environment["COPILOT_AUTO_UPDATE"])
        for (p in AcpEngines.all) assertFalse(p.environment.containsKey(p.tokenEnv))
    }

    @Test fun installsArePinnedAndChecksumVerified() {
        val cursor = AcpEngines.CURSOR.installCommand
        assertFalse("never the unpinned script", "cursor.com/install" in cursor)
        assertTrue(cursor.contains("downloads.cursor.com/lab/${AcpEngines.CURSOR_VERSION}/linux/"))
        assertTrue(cursor.contains("sha256sum -c -"))
        assertTrue(cursor.contains(AcpEngines.CURSOR_SHA256_ARM64) && cursor.contains(AcpEngines.CURSOR_SHA256_X64))
        assertTrue(cursor.lines().first() == "set -e")
        // The installed check and the launch point at the same pinned binary.
        assertEquals("/" + AcpEngines.CURSOR.binaryGuestPath, AcpEngines.CURSOR.launch.first())
        assertTrue(AcpEngines.CURSOR.versionCommand.startsWith(AcpEngines.CURSOR.launch.first()))
        assertTrue(AcpEngines.CURSOR.loginCommand.contains(AcpEngines.CURSOR.launch.first()))
        // RV-ACP MUST 2: Copilot has the same shape — our own pinned download, embedded sha256 checked before tar,
        // fail closed, then the binary must print exactly 1.0.98 before it reaches its versioned folder.
        val copilot = AcpEngines.COPILOT.installCommand
        assertFalse("never the mutable script", "gh.io" in copilot)
        assertFalse("never a script piped to a shell", Regex("""\|\s*(ba)?sh\b""").containsMatchIn(copilot))
        assertTrue(copilot.lines().first() == "set -e")
        assertTrue(copilot.contains("https://github.com/github/copilot-cli/releases/download/${AcpEngines.COPILOT_VERSION}/copilot-linux-"))
        assertEquals("a7509dcac0e5f22886788ba4c1e2f8b9b07367e84714e42b9e7cee4d8f9fa5f2", AcpEngines.COPILOT_SHA256_ARM64)
        assertEquals("87ddb4b3f98462b7cb13c0a6857c68ee410ec9673e2e5f64ee5bedad45825b05", AcpEngines.COPILOT_SHA256_X64)
        assertTrue(copilot.contains(AcpEngines.COPILOT_SHA256_ARM64) && copilot.contains(AcpEngines.COPILOT_SHA256_X64))
        val check = copilot.indexOf("sha256sum -c -")
        assertTrue(check > 0 && check < copilot.indexOf("tar "))
        assertTrue("sha256sum missing = refuse", copilot.contains("command -v sha256sum") && copilot.indexOf("command -v sha256sum") < copilot.indexOf("curl "))
        val version = copilot.indexOf("Copilot CLI 1.0.98([^0-9]|$)")
        assertTrue("version checked before the binary is moved in place", version > 0 && version < copilot.indexOf("mv "))
        assertEquals("/" + AcpEngines.COPILOT.binaryGuestPath, AcpEngines.COPILOT.launch.first())
        assertTrue(AcpEngines.COPILOT.versionCommand.contains(AcpEngines.COPILOT.launch.first() + " --version"))
        assertTrue(AcpEngines.COPILOT.versionCommand.contains("grep -qE 'Copilot CLI 1.0.98([^0-9]|$)'"))
        assertTrue(AcpEngines.COPILOT.loginCommand.startsWith(AcpEngines.COPILOT.launch.first()))
        assertFalse(AcpEngines.COPILOT.installDisplay.contains("SHA256SUMS"))
        for (p in AcpEngines.all) assertFalse(p.installDisplay.contains("\n"))
    }

    /** RV-ACP S4: the launch wrapper sends the agent's stderr to its own file; stdout carries the JSON-RPC lines only. */
    @Test fun stderrIsSeparatedFromTheJsonRpcStream() {
        val dir = Files.createTempDirectory("acp-launch").toFile()
        try {
            val err = File(dir, "agent.err")
            val argv = AcpLaunch.withSeparateStderr(listOf("/bin/sh", "-c", "echo '{\"jsonrpc\":\"2.0\"}'; echo 'warn: slow disk' >&2; echo '{\"id\":1}'"))
            assertEquals(listOf("/bin/sh", "-c"), argv.take(2))
            val pb = ProcessBuilder(argv).redirectErrorStream(true)
            pb.environment()[AcpLaunch.STDERR_ENV] = err.absolutePath
            val proc = pb.start()
            val out = proc.inputStream.readBytes().toString(Charsets.UTF_8)
            assertEquals(0, proc.waitFor())
            assertEquals(listOf("{\"jsonrpc\":\"2.0\"}", "{\"id\":1}"), out.trim().lines())
            assertEquals("warn: slow disk", err.readText().trim())
            assertEquals("warn: slow disk", AcpLaunch.tail(err).trim())
            err.writeText("x".repeat(5000) + "\nlast line\n")
            assertEquals("last line", AcpLaunch.tail(err).trim())
            assertEquals("", AcpLaunch.tail(File(dir, "missing")))
        } finally {
            dir.deleteRecursively()
        }
    }
}
