package com.jarves.mh.hooks

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Outlaw 2.0 item 3: the approval channel on a unix socket at `<approvals dir>/approval.sock` — the same folder the hook
 * already writes its requests to, so its guest path (`$base/approval.sock`) never changes when the app restarts (the
 * loopback port does, and is baked into the hook). The app is the SERVER: a guest process can only be a client, exactly
 * like the loopback socket, so nothing in the guest can answer an approval (SEC-P5 unchanged). The hook falls back to the
 * loopback socket only when it cannot connect here; a connection that gives no decision is a deny (fail-closed).
 * [ApprovalChannelSupervisor] re-creates an endpoint whose socket file vanished or whose listener died.
 */
object ApprovalUnixEndpoint {
    const val FILE_NAME = "approval.sock"
    /** sun_path is 108 bytes on Linux; a longer path cannot be bound (the hook then uses the loopback socket). */
    const val MAX_PATH = 107

    private class Endpoint(val file: File, val server: LocalServerSocket, val socket: LocalSocket) {
        @Volatile var alive = true
    }

    private val endpoints = ConcurrentHashMap<String, Endpoint>()
    private val workers = Executors.newCachedThreadPool { r -> Thread(r, "outlaw-approval-unix").apply { isDaemon = true } }

    /** Robolectric and the plain JVM tests have no unix sockets; they drive [ApprovalChannel.serveStreams] directly. */
    private val supported: Boolean get() = onRealDevice()

    /** True on a phone (not Robolectric, not the android.jar stubs of a plain JVM test). */
    fun onRealDevice(): Boolean =
        runCatching { android.os.Build.VERSION.SDK_INT > 0 && android.os.Build.FINGERPRINT?.contains("robolectric") != true }.getOrDefault(false)

    fun socketFile(dir: File): File = File(dir, FILE_NAME)

    /** Opens (or re-opens) the endpoint of [dir]; false when unix sockets cannot be used there (the loopback stays). */
    @Synchronized
    fun ensure(dir: File): Boolean {
        if (!supported) return false
        val file = socketFile(dir)
        val key = file.absolutePath
        endpoints[key]?.let { if (it.alive && file.exists()) return true; close(dir) }
        if (key.toByteArray(Charsets.UTF_8).size > MAX_PATH) return false
        return runCatching {
            dir.mkdirs()
            file.delete()
            val socket = LocalSocket(LocalSocket.SOCKET_STREAM)
            socket.bind(LocalSocketAddress(key, LocalSocketAddress.Namespace.FILESYSTEM))
            val ep = Endpoint(file, LocalServerSocket(socket.fileDescriptor), socket)
            endpoints[key] = ep
            workers.execute { acceptLoop(ep) }
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun close(dir: File) {
        val ep = endpoints.remove(socketFile(dir).absolutePath) ?: return
        ep.alive = false
        runCatching { ep.server.close() }
        runCatching { ep.socket.close() }
        runCatching { ep.file.delete() }
    }

    /** True when [dir]'s endpoint listens and its socket file is in place. */
    fun healthy(dir: File): Boolean = endpoints[socketFile(dir).absolutePath]?.let { it.alive && it.file.exists() } == true

    private fun acceptLoop(ep: Endpoint) {
        try {
            while (ep.alive) {
                val c = ep.server.accept()
                workers.execute {
                    try {
                        c.soTimeout = 10_000
                        ApprovalChannel.serveStreams(c.inputStream, c.outputStream)
                    } catch (_: Exception) {
                        // A broken connection is a deny for that hook (it reads no decision).
                    } finally {
                        runCatching { c.close() }
                    }
                }
            }
        } catch (_: Exception) {
            // The listener died: the supervisor sees it (alive = false) and re-opens it.
        } finally {
            ep.alive = false
        }
    }
}
