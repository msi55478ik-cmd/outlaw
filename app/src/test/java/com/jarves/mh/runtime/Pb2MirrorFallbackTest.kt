package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** PB2-12 (RV-B S1): the mirror answers 200 with bytes that fail the sha256 pin -> the bundle comes from upstream. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Pb2MirrorFallbackTest {
    private val payload = ByteArray(300_000) { (it * 7 % 253).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val servers = mutableListOf<ServerSocket>()
    @After fun stop() { servers.forEach { it.close() } }

    private fun serve(bytes: ByteArray, hits: AtomicInteger): String {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).also { servers += it }
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                client.use {
                    val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    while (true) { val line = input.readLine() ?: break; if (line.isEmpty()) break }
                    hits.incrementAndGet()
                    val out = it.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                    out.write(bytes); out.flush()
                }
            }
        }
        return "http://127.0.0.1:${socket.localPort}/bundle.tar.zst"
    }

    @Test fun badBytesFromTheMirrorAreFetchedFromUpstream() = runBlocking {
        val mirrorHits = AtomicInteger(); val upstreamHits = AtomicInteger()
        val bad = payload.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
        val mirror = serve(bad, mirrorHits)
        val upstream = serve(payload, upstreamHits)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val target = File(context.cacheDir, "pb2dl/bundle.tar.zst").apply { parentFile!!.mkdirs(); delete() }
        RuntimeInstaller(context).apply { retryDelayUnitMs = 1L }.downloadVerified(mirror, target, sha, fallbackUrl = upstream) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
        assertEquals(1, mirrorHits.get())
        assertEquals(1, upstreamHits.get())
    }
}
