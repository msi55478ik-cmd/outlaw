package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.4.1: bundle downloads survive a slow, dropping 4G link by resuming with Range. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DownloadRetryTest {
    private val payload = ByteArray(1_000_000) { (it * 31 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val ranges = Collections.synchronizedList(mutableListOf<String?>())
    private var server: ServerSocket? = null

    @After fun stop() { server?.close() }

    /** Serves [payload] with Range support on a raw socket; [behaviour] decides per request (1-based). */
    private fun serve(behaviour: (request: Int) -> String): String {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = socket
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                client.use { handle(it, behaviour) }
            }
        }
        return "http://127.0.0.1:${socket.localPort}/bundle"
    }

    private fun handle(client: Socket, behaviour: (request: Int) -> String) {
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
        when (val mode = behaviour(ranges.size)) {
            "drop", "ok" -> {
                val status = if (start > 0L) "206 Partial Content" else "200 OK"
                val headers = buildString {
                    append("HTTP/1.1 $status\r\n")
                    append("Content-Length: ${payload.size - start}\r\n")
                    if (start > 0L) append("Content-Range: bytes $start-${payload.size - 1}/${payload.size}\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.ISO_8859_1))
                val end = if (mode == "drop") minOf(payload.size.toLong(), start + 200_000) else payload.size.toLong()
                out.write(payload, start.toInt(), (end - start).toInt())
                out.flush()
            }
            else -> {
                out.write("HTTP/1.1 $mode X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                out.flush()
            }
        }
    }

    private fun installer() = RuntimeInstaller(ApplicationProvider.getApplicationContext()).apply { retryDelayUnitMs = 1L }

    private fun destination() = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "dl/bundle.tar.zst")
        .apply { parentFile!!.mkdirs(); delete(); File(parentFile, "$name.part").delete() }

    @Test
    fun droppedConnectionsResumeWithRangeAndFinish() = runBlocking {
        val url = serve { if (it <= 3) "drop" else "ok" }
        val statuses = mutableListOf<String>()
        val target = destination()
        installer().downloadVerified(url, target, sha, onStatus = { statuses += it }) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
        assertEquals(4, ranges.size)
        assertEquals(listOf(null, "bytes=200000-", "bytes=400000-", "bytes=600000-"), ranges.toList())
        assertTrue(statuses.toString(), statuses.count { it.contains("2") && it.contains("${RuntimeInstaller.DOWNLOAD_ATTEMPTS}") } >= 1)
        assertEquals(6, statuses.size) // one retry line + one resume line per failure
        assertTrue(!File(target.parentFile, "${target.name}.part").exists())
    }

    @Test
    fun serverErrorsAreRetriedUpToTheLimit() = runBlocking {
        val url = serve { "503" }
        try {
            installer().downloadVerified(url, destination(), sha) { _, _ -> }
            fail("expected failure")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message.orEmpty().contains("503"))
        }
        assertEquals(RuntimeInstaller.DOWNLOAD_ATTEMPTS, ranges.size)
    }

    @Test
    fun notFoundFailsAtOnce() = runBlocking {
        val url = serve { "404" }
        try {
            installer().downloadVerified(url, destination(), sha) { _, _ -> }
            fail("expected failure")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message.orEmpty().contains("404"))
        }
        assertEquals(1, ranges.size)
    }

    @Test
    fun completePartAnsweredWith416IsVerifiedAndKept() = runBlocking {
        val url = serve { "416" }
        val target = destination()
        File(target.parentFile, "${target.name}.part").writeBytes(payload)
        installer().downloadVerified(url, target, sha) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
        assertEquals(listOf("bytes=1000000-"), ranges.toList())
    }
}
