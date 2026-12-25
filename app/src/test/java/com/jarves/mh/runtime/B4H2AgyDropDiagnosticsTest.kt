package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B4H2: an agy turn that ends on the network leaves one line in the in-app log that tells the next drop's cause — the
 * turn's time and the time since agy's last byte, the network at that moment, the changes during the turn, foreground
 * or not, Doze / savers — and agy's own last network line from its log, masked (Guest's log of 2026-10-28 had only
 * agy's « network issue connecting to the server »).
 */
class B4H2AgyDropDiagnosticsTest {
    private val context = AgyDropContext(
        turnMs = 627_000, sinceLastByteMs = 38_400, network = "validated wifi", addresses = "IPv4+IPv6",
        pathChanges = 1, dnsChanges = 0, foreground = false, deviceIdle = false, powerSave = true, dataSaver = false,
        agyLog = "http2: client connection lost",
    )

    @Test fun theLineSaysEverythingTheNextDropNeeds() {
        val line = agyDropLine(context)
        assertTrue(line, line.startsWith("drop context: "))
        listOf(
            "turn 10 min 27 s", "last agy byte 38 s before the drop", "network validated wifi (IPv4+IPv6)",
            "1 network change and 0 DNS change during the turn", "app in the background", "doze off", "battery saver on",
            "data saver off", "agy log: http2: client connection lost",
        ).forEach { assertTrue("« $it » in « $line »", line.contains(it)) }
        assertFalse(agyDropLine(context.copy(agyLog = null)).contains("agy log"))
        assertTrue(agyDropLine(context.copy(foreground = true, pathChanges = 0, turnMs = 59_000)).let { it.contains("app in the foreground") && it.contains("turn 59 s") && it.contains("0 network change") })
    }

    @Test fun agysOwnLastNetworkLineIsFoundAndMasked() {
        val log = """
            I1028 20:19:31 server.go:88] streaming generateContent for guest@example.com
            W1028 20:29:41 http.go:120] retrying after error: read tcp 10.0.0.2:51320->142.250.1.1:443: read: connection reset by peer
            E1028 20:29:57 stream.go:301] rpc error: code = Unavailable desc = http2: client connection lost key=AIzaSyA1234567890abcdefghijklmnopqrstuv
            I1028 20:29:57 cli.go:12] turn ended
        """.trimIndent()
        val line = agyLogNetworkLine(log)!!
        assertTrue(line, line.contains("http2: client connection lost"))
        assertFalse("no key in the log", line.contains("AIzaSyA1234567890"))
        assertTrue(line.length <= 300)
        assertNull(agyLogNetworkLine("I1028 20:19:31 cli.go:12] turn ended\n"))
        assertFalse("no email", agyLogNetworkLine("E1 x] dial tcp: lookup for guest@example.com failed")!!.contains("guest@example.com"))
    }

    @Test fun neverLongerThanTheLogLineBound() {
        val long = agyDropLine(context.copy(agyLog = "x".repeat(2_000)))
        assertTrue(long.length <= 700)
        assertEquals(1, long.lines().size)
    }
}
