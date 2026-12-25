package com.jarves.mh.outlaw.vault

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/** What a `request_secret` call (or an MCP OAuth « reconnecter ») asks the person for. */
data class SecretRequest(
    val service: String,
    val label: String,
    val purpose: String,
    val kind: Kind,
    val namespace: String,
    val slot: String,
    val mcpServer: String? = null,
    /** 0.2.0 (Muse « Stockage sécurisé »): the API host the key is for, shown on the card and the sheet (never a value). */
    val host: String? = null,
    /** DR-MCPX MUST-2 (MCPX-A4-e): the project asking, so the card shows in that mission's chat and names it. */
    val projectId: String? = null,
    val projectName: String? = null,
    val id: String = UUID.randomUUID().toString(),
) {
    enum class Kind { API_KEY, OAUTH }
    val handle: SecretHandle get() = SecretHandle.of(namespace, slot)
}

/** The answer a requester gets: a handle or a status, never a value. */
sealed interface SecretRequestResult {
    /**
     * 0.2.5 key card: [last4] is the card's « ••••1a2b » (null under 12 characters), shown in the chat only — never sent
     * to the model; [verified] says the service's cheap read call accepted the key before it was saved.
     */
    data class Stored(val handle: SecretHandle, val last4: String? = null, val verified: Boolean = false) : SecretRequestResult
    data class OAuthConnected(val handle: SecretHandle) : SecretRequestResult
    object Cancelled : SecretRequestResult
    /** 0.2.5 (OpenBot): nobody answered the card in [VaultCardBus.TIMEOUT_MILLIS]; the agent may send it once more. */
    object Expired : SecretRequestResult
}

fun interface SecretRequester {
    suspend fun request(req: SecretRequest): SecretRequestResult
}

/**
 * The in-process bridge between a run and the in-chat vault card (DECISION MCPX-A2): the run suspends on [request];
 * the card stores the typed value with [SecretVault.store] itself and completes with the handle only. The value never
 * crosses this bus, a reply file, the journal or a tool result.
 */
object VaultCardBus : SecretRequester {
    private val waiting = HashMap<String, CompletableDeferred<SecretRequestResult>>()
    private val _pending = MutableStateFlow<List<SecretRequest>>(emptyList())
    val pending: StateFlow<List<SecretRequest>> = _pending

    /** Set by the app (first composition of a vault card host): posts the « clé demandée » notification. Never sees a value. */
    @Volatile var onNewRequest: ((SecretRequest) -> Unit)? = null
    @Volatile var onRequestDone: ((SecretRequest) -> Unit)? = null

    /** 0.2.5 (OpenBot): a card nobody answers expires after 10 minutes. */
    const val TIMEOUT_MILLIS = 10 * 60_000L

    override suspend fun request(req: SecretRequest): SecretRequestResult = request(req, TIMEOUT_MILLIS)

    suspend fun request(req: SecretRequest, timeoutMillis: Long): SecretRequestResult {
        val d = CompletableDeferred<SecretRequestResult>()
        synchronized(waiting) { waiting[req.id] = d }
        _pending.update { it + req }
        runCatching { onNewRequest?.invoke(req) } // MCPX-A4-e: the approval-channel notification (app in background)
        return try { kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) { d.await() } ?: SecretRequestResult.Expired } finally {
            synchronized(waiting) { waiting.remove(req.id) }
            _pending.update { l -> l.filterNot { it.id == req.id } }
            runCatching { onRequestDone?.invoke(req) }
        }
    }

    /** The card: called after it stored the value itself (or on « Annuler »). */
    fun complete(requestId: String, result: SecretRequestResult) {
        synchronized(waiting) { waiting[requestId] }?.complete(result)
    }

    /** The card's save path in one call: store, then answer with the handle. */
    fun storeAndComplete(vault: SecretVault, req: SecretRequest, value: CharArray): SecretHandle {
        val h = vault.store(req.namespace, req.slot, req.label, value, req.service)
        if (req.namespace == "mcp") McpKeyOrigins.forget(vault, h) // MCPX-A7-c: a freshly stored key binds on its next use
        complete(req.id, SecretRequestResult.Stored(h))
        return h
    }
}
