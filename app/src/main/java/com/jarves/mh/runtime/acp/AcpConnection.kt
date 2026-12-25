package com.jarves.mh.runtime.acp

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * One JSON-RPC 2.0 message per line (ACP over stdio, newline-delimited JSON). [readLine] may block; it is only
 * called on [Dispatchers.IO]. null = end of stream (the agent process is gone).
 */
interface AcpTransport {
    fun readLine(): String?
    fun writeLine(line: String)
    fun close()
}

/** A JSON-RPC error answer (from the agent, or thrown by a request handler to answer the agent with it). */
class AcpRpcException(val code: Int, message: String) : Exception(message)

/** The agent's stream ended (crash, exit, stop) while something still waited on it. */
class AcpClosedException(message: String) : Exception(message)

/**
 * The JSON-RPC layer of the ACP client: id correlation for our requests, in-order delivery of the agent's
 * notifications (streamed `session/update` must keep its order), and one coroutine per request from the agent
 * (`session/request_permission` waits for a person, so it must not stall the reader).
 *
 * Lines that are not JSON-RPC 2.0 objects go to [onNoise]: the app's process launcher merges stderr into the same
 * capture as stdout, so agent logs arrive interleaved with protocol lines.
 */
class AcpConnection(
    private val transport: AcpTransport,
    private val scope: CoroutineScope,
    private val onNotification: suspend (method: String, params: JSONObject) -> Unit,
    private val onRequest: suspend (method: String, params: JSONObject) -> JSONObject,
    private val onNoise: (String) -> Unit = {},
    private val onClosed: (String) -> Unit = {},
    /** The answer to a request from the agent whose handling was cancelled; null = a JSON-RPC « cancelled » error. */
    private val cancelledAnswer: (method: String) -> JSONObject? = { null },
) {
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JSONObject>>()
    private val incoming = ConcurrentHashMap.newKeySet<Job>()
    private val writeLock = Any()
    private var reader: Job? = null

    /** Why the stream ended; null while it is open. */
    @Volatile var closedReason: String? = null
        private set

    val isOpen: Boolean get() = closedReason == null

    fun start() {
        if (reader != null) return
        reader = scope.launch(Dispatchers.IO) { readLoop() }
    }

    /**
     * Sends a request and suspends until its answer. [timeoutMs] > 0 bounds the wait (handshake calls: an agent that
     * hangs at start-up must not hold the turn forever); the turn's own prompt passes 0 (it lasts as long as the work).
     */
    suspend fun request(method: String, params: JSONObject = JSONObject(), timeoutMs: Long = 0L): JSONObject {
        closedReason?.let { throw AcpClosedException(it) }
        val id = nextId.getAndIncrement()
        val answer = CompletableDeferred<JSONObject>()
        pending[id] = answer
        try {
            try {
                write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params))
            } catch (e: java.io.IOException) {
                throw AcpClosedException(closedReason ?: "Writing to the agent failed: ${e.message ?: "closed pipe"}")
            }
            // The stream may have ended between the check above and the registration.
            closedReason?.let { answer.completeExceptionally(AcpClosedException(it)) }
            if (timeoutMs <= 0L) return answer.await()
            return withTimeoutOrNull(timeoutMs) { answer.await() }
                ?: throw AcpRpcException(REQUEST_TIMEOUT, "No answer to $method within ${(timeoutMs + 999) / 1000} s")
        } finally {
            pending.remove(id)
        }
    }

    fun notify(method: String, params: JSONObject = JSONObject()) {
        if (!isOpen) return
        runCatching { write(JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params)) }
    }

    /** Cancels every request from the agent still being handled (a cancelled turn: open permissions are refused). */
    fun cancelIncoming() {
        incoming.toList().forEach { it.cancel() }
    }

    /** Ends the conversation from our side (stop); every waiter fails with [reason]. */
    fun close(reason: String) {
        markClosed(reason)
        runCatching { transport.close() }
        reader?.cancel()
    }

    private fun write(frame: JSONObject) {
        val line = frame.toString()
        synchronized(writeLock) { transport.writeLine(line) }
    }

    private suspend fun readLoop() {
        try {
            while (true) {
                val line = transport.readLine() ?: break
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val message = if (trimmed.startsWith("{")) runCatching { JSONObject(trimmed) }.getOrNull() else null
                if (message == null || message.optString("jsonrpc") != "2.0") {
                    onNoise(line)
                    continue
                }
                dispatch(message)
            }
            markClosed("The agent closed its output stream")
        } catch (e: CancellationException) {
            markClosed(closedReason ?: "Stopped")
            throw e
        } catch (e: Exception) {
            markClosed("Reading the agent failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun dispatch(message: JSONObject) {
        val method = message.optString("method", "")
        val hasId = message.has("id") && !message.isNull("id")
        when {
            method.isNotEmpty() && hasId -> {
                val id = message.get("id")
                val params = message.optJSONObject("params") ?: JSONObject()
                val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    try {
                        val result = try {
                            onRequest(method, params)
                        } catch (e: AcpRpcException) {
                            respondError(id, e.code, e.message ?: "error")
                            return@launch
                        } catch (e: CancellationException) {
                            withContext(NonCancellable) {
                                val answer = cancelledAnswer(method)
                                if (answer != null) respond(id, answer) else respondError(id, REQUEST_CANCELLED, "Request cancelled")
                            }
                            throw e
                        } catch (e: Exception) {
                            respondError(id, INTERNAL_ERROR, e.message ?: "internal error")
                            return@launch
                        }
                        withContext(NonCancellable) { respond(id, result) }
                    } finally {
                        coroutineContext[Job]?.let { incoming.remove(it) }
                    }
                }
                incoming += job
                job.start()
            }
            method.isNotEmpty() -> onNotification(method, message.optJSONObject("params") ?: JSONObject())
            hasId -> {
                val id = message.optLong("id", -1L)
                val waiter = pending[id] ?: return
                val error = message.optJSONObject("error")
                if (error != null) {
                    waiter.completeExceptionally(AcpRpcException(error.optInt("code", INTERNAL_ERROR), error.optString("message", "error")))
                } else {
                    waiter.complete(message.optJSONObject("result") ?: JSONObject())
                }
            }
            else -> onNoise(message.toString())
        }
    }

    private fun respond(id: Any, result: JSONObject) {
        if (!isOpen) return
        runCatching { write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)) }
    }

    private fun respondError(id: Any, code: Int, text: String) {
        if (!isOpen) return
        runCatching {
            write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", JSONObject().put("code", code).put("message", text)))
        }
    }

    private fun markClosed(reason: String) {
        synchronized(this) {
            if (closedReason != null) return
            closedReason = reason
        }
        pending.values.forEach { it.completeExceptionally(AcpClosedException(reason)) }
        // A permission still waiting for a person is answered by its own cancellation path (refused).
        incoming.toList().forEach { it.cancel() }
        onClosed(reason)
    }

    companion object {
        const val METHOD_NOT_FOUND = -32601
        const val INTERNAL_ERROR = -32603
        const val REQUEST_CANCELLED = -32800
        /** Ours (implementation-defined range): the agent did not answer a bounded request in time. */
        const val REQUEST_TIMEOUT = -32001
    }
}
