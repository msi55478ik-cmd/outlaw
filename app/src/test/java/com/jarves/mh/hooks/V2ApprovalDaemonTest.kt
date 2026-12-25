package com.jarves.mh.hooks

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 2.0 item 3: the supervised approval channel — PING health check, restart + backoff, the unix-socket endpoint the hook
 * prefers (driven here by a JDK unix server and the hook's real perl client), and fail-closed everywhere.
 */
class V2ApprovalDaemonTest {
    private fun serve(line: String): String {
        val out = ByteArrayOutputStream()
        ApprovalChannel.serveStreams(ByteArrayInputStream(line.toByteArray()), out)
        return out.toString(Charsets.UTF_8.name())
    }

    @Test fun pingAnswersPongOverTheLoopbackListener() {
        val port = ApprovalChannel.port()
        assertTrue(port > 0)
        assertTrue(ApprovalChannelSupervisor.probe(port))
        assertFalse(ApprovalChannelSupervisor.probe(0))
    }

    @Test fun unknownOrMalformedRequestsNeverGetAnAllow() {
        assertTrue(serve("PING\n").startsWith("PONG"))
        val unknown = serve("WAIT nobody__1-2 ${"a".repeat(64)}\n")
        assertTrue(unknown, unknown.contains("\"decision\":\"deny\""))
        assertEquals("", serve("ANS x allow\n"))
        assertEquals("", serve("WAIT a b c\n"))
    }

    @Test fun supervisorRestartsADeadListenerWithBackoff() {
        var tcpUp = false
        var restarted = 0
        val reopened = mutableListOf<File>()
        val dir = File("/tmp/x")
        val sup = ApprovalChannelSupervisor(
            probeTcp = { tcpUp },
            restartTcp = { restarted++; 0 },
            dirs = { listOf(dir) },
            unixHealthy = { false },
            reopenUnix = { reopened += it; true },
        )
        assertFalse(sup.checkOnce())
        assertFalse(sup.checkOnce())
        assertEquals(2, sup.failures)
        assertEquals(2, restarted)
        assertEquals(listOf(dir, dir), reopened)
        tcpUp = true
        assertTrue(sup.checkOnce())
        assertEquals(0, sup.failures)
        assertEquals(listOf(1_000L, 1_000L, 2_000L, 4_000L, 32_000L, 60_000L, 60_000L), listOf(0, 1, 2, 3, 6, 7, 30).map { ApprovalChannelSupervisor.Backoff.delayMs(it) })
    }

    @Test fun supervisorRestartThatAnswersCountsAsHealthy() {
        var up = false
        val sup = ApprovalChannelSupervisor(probeTcp = { up }, restartTcp = { up = true; 1 }, dirs = { emptyList() }, unixHealthy = { true }, reopenUnix = { true })
        assertTrue(sup.checkOnce())
        assertEquals(1, sup.restarts)
    }

    @Test fun theHookPrefersTheUnixSocketAndOnlyFallsBackWhenItCannotConnect() {
        val script = ApprovalProtocol.script(4242)
        val unix = script.indexOf("sock=\"\$base/approval.sock\"")
        val tcp = script.indexOf("/dev/tcp/127.0.0.1/")
        assertTrue(unix in 1 until tcp)
        assertTrue(script.contains("[ \"\$urc\" -eq 3 ] ||"))
        assertFalse(script.contains("@UNIX_CLIENT@"))
        assertFalse("no single quote in the perl word", ApprovalProtocol.UNIX_CLIENT.contains('\''))
    }

    private fun perl(sock: String, waitS: Int): Pair<Int, String> {
        val p = ProcessBuilder("bash", "-c", "printf 'WAIT id1 abc\\n' | perl -e '${ApprovalProtocol.UNIX_CLIENT}' \"\$0\" \"\$1\"", sock, waitS.toString())
            .redirectErrorStream(true).start()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return p.exitValue() to p.inputStream.readBytes().decodeToString()
    }

    private fun hasPerl() = runCatching { ProcessBuilder("perl", "-MIO::Socket::UNIX", "-e", "1").start().waitFor() == 0 }.getOrDefault(false)

    @Test fun perlClientTalksToAUnixServerAndFailsClosed() {
        assumeTrue("perl with IO::Socket::UNIX", hasPerl())
        val dir = Files.createTempDirectory("v2d").toFile()
        val sock = File(dir, ApprovalUnixEndpoint.FILE_NAME)
        // No socket: exit 3 (the hook falls back to the loopback socket).
        assertEquals(3, perl(sock.path, 2).first)

        // The app's side, played by a one-shot perl unix server (the JVM test classpath has no unix sockets).
        fun server(answer: String, holdS: Double = 0.0): Process {
            sock.delete()
            val code = "my ${'$'}s = IO::Socket::UNIX->new(Local => ${'$'}ARGV[0], Listen => 1) or die; my ${'$'}c = ${'$'}s->accept; " +
                "my ${'$'}l = <${'$'}c>; die unless ${'$'}l eq qq(WAIT id1 abc\\n); select(undef, undef, undef, ${'$'}ARGV[2]); " +
                "print ${'$'}c ${'$'}ARGV[1] . qq(\\n) if length ${'$'}ARGV[1]; close ${'$'}c"
            val p = ProcessBuilder("perl", "-MIO::Socket::UNIX", "-e", code, sock.path, answer, holdS.toString()).redirectErrorStream(true).start()
            val until = System.currentTimeMillis() + 10_000
            while (!sock.exists() && System.currentTimeMillis() < until) Thread.sleep(20)
            return p
        }
        // The app's answer is printed as is.
        var t = server("""{"decision":"allow"}""")
        assertEquals(0 to "{\"decision\":\"allow\"}\n", perl(sock.path, 5))
        assertTrue(t.waitFor(10, TimeUnit.SECONDS))
        // The app closed without a word: empty, not exit 3 → the hook denies (no second wait on the loopback).
        t = server("")
        val closed = perl(sock.path, 5)
        assertEquals("", closed.second)
        assertTrue(closed.first != 3)
        assertTrue(t.waitFor(10, TimeUnit.SECONDS))
        // No answer within the wait: exit 4 → deny.
        t = server("", holdS = 2.5)
        assertEquals(4, perl(sock.path, 1).first)
        t.waitFor(10, TimeUnit.SECONDS)
        dir.deleteRecursively()
    }
}
