package com.jarves.mh.ui.firstrun

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.ui.StartupStage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections
import kotlin.concurrent.thread

/** S2: the Linux download survives 4G drops AND an app restart: the .part stays and the next installer resumes it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RuntimeDownloadResumeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val payload = ByteArray(1_000_000) { (it * 7 % 253).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

    private fun installer() = RuntimeInstaller(context).apply { retryDelayUnitMs = 1L }

    /** The real downloads folder, so [RuntimeInstaller.pendingDownloadBytes] sees what a restarted app would see. */
    private fun target() = File(context.cacheDir, "runtime-downloads/ubuntu-test.tar.zst").apply {
        parentFile!!.mkdirs(); delete(); File(parentFile, "$name.part").delete()
    }

    @Test
    fun droppedEveryTimeKeepsThePartThenARestartedInstallerResumesIt() = runBlocking {
        val file = target()
        val attempts = RuntimeInstaller.DOWNLOAD_ATTEMPTS
        RangeServer(payload) { 40_000 }.use { cut ->
            try {
                installer().downloadVerified(cut.url, file, sha) { _, _ -> }
                fail("every attempt was cut")
            } catch (expected: java.io.IOException) {
                // the network never came back during this run
            }
            assertEquals(attempts, cut.ranges.size)
        }
        val part = File(file.parentFile, "${file.name}.part")
        assertTrue(part.isFile)
        assertEquals(attempts * 40_000L, part.length())
        assertEquals(part.length(), installer().pendingDownloadBytes())
        val shown = RuntimeDownload.ui(StartupStage.SETUP_REQUIRED, 0f, null, online = true, pendingBytes = part.length(), stalledMs = 0)
        assertEquals(DownloadPhase.INTERRUPTED, shown.phase)
        assertTrue(shown.canResume)

        // App restart: a NEW installer, the network is back. It asks only for the missing bytes.
        val kept = part.length()
        RangeServer(payload) { Int.MAX_VALUE }.use { good ->
            var lastTotal = 0L
            installer().downloadVerified(good.url, file, sha) { _, total -> lastTotal = total }
            assertEquals(listOf<String?>("bytes=$kept-"), good.ranges.toList())
            assertTrue(lastTotal > 0L)
        }
        assertArrayEquals(payload, file.readBytes())
        assertFalse(part.exists())
        assertEquals(0L, installer().pendingDownloadBytes())
        file.delete()
        Unit
    }

    @Test
    fun phasesFollowTheRealInstallerState() {
        val bytes = 300L to 1_000L
        assertEquals(DownloadPhase.NOT_STARTED, RuntimeDownload.ui(StartupStage.SETUP_REQUIRED, 0f, null, true, 0L, 0L).phase)
        assertEquals(DownloadPhase.DOWNLOADING, RuntimeDownload.ui(StartupStage.INSTALLING, 0.1f, bytes, true, 0L, 0L).phase)
        val weakOffline = RuntimeDownload.ui(StartupStage.INSTALLING, 0.1f, bytes, false, 0L, 0L)
        assertEquals(DownloadPhase.WEAK_NETWORK, weakOffline.phase)
        assertEquals(300L, weakOffline.downloaded)
        assertEquals(DownloadPhase.WEAK_NETWORK, RuntimeDownload.ui(StartupStage.INSTALLING, 0.1f, bytes, true, 0L, RuntimeDownload.STALL_MS).phase)
        assertEquals(DownloadPhase.INSTALLING, RuntimeDownload.ui(StartupStage.INSTALLING, 0.6f, 1_000L to 1_000L, true, 0L, 60_000L).phase)
        val stopped = RuntimeDownload.ui(StartupStage.ERROR, 0.1f, bytes, true, 500L, 0L)
        assertEquals(DownloadPhase.INTERRUPTED, stopped.phase)
        assertEquals(500L, stopped.downloaded)
        assertTrue(RuntimeDownload.shouldAutoResume(stopped, online = true, stoppedOffline = true))
        assertFalse(RuntimeDownload.shouldAutoResume(stopped, online = false, stoppedOffline = true))
        assertFalse(RuntimeDownload.shouldAutoResume(stopped, online = true, stoppedOffline = false))
    }
}

/** A tiny HTTP server with Range support; [chunk] bytes per answer, then the connection drops (a 4G cut). */
internal class RangeServer(private val payload: ByteArray, private val chunk: (request: Int) -> Int) : AutoCloseable {
    val ranges: MutableList<String?> = Collections.synchronizedList(mutableListOf<String?>())
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${socket.localPort}/rootfs"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                client.use { handle(it) }
            }
        }
    }

    private fun handle(client: Socket) {
        val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        var range: String? = null
        while (true) {
            val line = input.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        ranges += range
        val start = range?.removePrefix("bytes=")?.removeSuffix("-")?.toLongOrNull() ?: 0L
        val out = client.getOutputStream()
        val status = if (start > 0L) "206 Partial Content" else "200 OK"
        val headers = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Length: ${payload.size - start}\r\n")
            if (start > 0L) append("Content-Range: bytes $start-${payload.size - 1}/${payload.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.ISO_8859_1))
        val end = minOf(payload.size.toLong(), start + chunk(ranges.size))
        out.write(payload, start.toInt(), (end - start).toInt())
        out.flush()
    }

    override fun close() = socket.close()
}
