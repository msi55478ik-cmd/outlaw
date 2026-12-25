package com.jarves.mh.runtime.acp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * v2k: an ACP agent's connection kept between two messages of the same chat: the client, its reader (in [scope], owned
 * by the link, not by a turn) and the ACP session that already holds the chat. Each turn takes it over with [attach]
 * (its own permission gate, chat stream and noise buffer); between turns ([detach]) a permission the agent might still
 * ask is refused and anything it streams is dropped. Nothing of a turn's text is kept here.
 */
class AcpWarmLink internal constructor(val transport: AcpTransport) {
    internal val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var permissions: AcpPermissionHandler = REFUSE
    @Volatile private var updates: suspend (AcpUpdate) -> Unit = {}
    @Volatile private var noise: (String) -> Unit = {}

    lateinit var client: AcpClient
        private set

    /** The agent's ACP session id (set once `session/new` answered). */
    @Volatile var sessionId: String = ""
        internal set

    /** The connection is open (the agent did not close its stream and nobody closed it). */
    val isOpen: Boolean get() = this::client.isInitialized && client.closedReason == null

    internal fun permissionRoute() = AcpPermissionHandler { request -> permissions.decide(request) }
    internal fun updateRoute(): suspend (AcpUpdate) -> Unit = { update -> updates(update) }
    internal fun noiseRoute(): (String) -> Unit = { line -> noise(line) }

    /** A turn takes the connection over. */
    internal fun attach(client: AcpClient, permissions: AcpPermissionHandler, updates: suspend (AcpUpdate) -> Unit, noise: (String) -> Unit) {
        this.client = client
        this.permissions = permissions
        this.updates = updates
        this.noise = noise
    }

    /** The turn is over: nothing reaches its chat any more, and any permission is refused. */
    internal fun detach() {
        permissions = REFUSE
        updates = {}
        noise = {}
    }

    /** v2k liveness: the agent answers a request within [timeoutMs] ([AcpClient.ping]). */
    suspend fun ping(timeoutMs: Long): Boolean = isOpen && client.ping(timeoutMs)

    /** Ends the connection (stdin closed, the reader stopped); the process itself is stopped by its owner. */
    fun close(reason: String) {
        detach()
        if (this::client.isInitialized) client.close(reason)
        scope.cancel()
    }

    private companion object {
        /** Between turns no one can answer: the agent's own refusal option, never an allow. */
        val REFUSE = AcpPermissionHandler { request -> request.refusal() }
    }
}
