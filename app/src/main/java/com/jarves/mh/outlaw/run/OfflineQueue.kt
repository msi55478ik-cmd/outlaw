package com.jarves.mh.outlaw.run

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** One message typed while the network was gone: it waits « En attente du réseau » and goes out on reconnect. */
data class OfflineMessage(val id: String, val runId: String, val chatId: String, val text: String, val createdAt: Long)

/**
 * RV-H6b M2: words whose run ended before they could reach it. Kept (same file), never dropped silently: the run's end card
 * says « N message(s) non remis », and when the run was not cancelled by the person the chat sends them as its next
 * message (« En file », removable) — [cancelled] ones (Arrêter, Arrêt d'urgence) are never sent on their own.
 */
data class UndeliveredMessage(val message: OfflineMessage, val cancelled: Boolean)

/**
 * The offline queue of the new app (scope 10, NATIVE_HARNESS §11): its own file, schema 1 — no import of 0.4's
 * `queuedSends`. The host puts here the words for a run that cannot take them now (the run waits for the network, or
 * the phone is offline); [flush] delivers them in order on reconnect, oldest first, and stops at the first one that
 * cannot go yet so the order is kept. Written atomically (temp file + rename); a file of another schema is ignored.
 * The chat composer's own offline sends keep their queued card (SendGate QUEUE_UNTIL_ONLINE).
 */
class OfflineQueue(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val lock = Any()
    /** PB2-6: ids being handed to an engine by [flush] right now; [retire] leaves them alone (no double delivery). */
    private val inFlight = HashSet<String>()
    /** PB2-6: runs retired while one of their words was in flight, with the run's cancelled flag. */
    private val retiredWhileInFlight = HashMap<String, Boolean>()
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<OfflineMessage>> = _items.asStateFlow()
    private val _undelivered = MutableStateFlow(pruned(loadUndelivered()))
    val undelivered: StateFlow<List<UndeliveredMessage>> = _undelivered.asStateFlow()

    /** [runId] ended: its waiting words move to [undelivered] (oldest first) and are returned. */
    fun retire(runId: String, cancelled: Boolean): List<OfflineMessage> = synchronized(lock) {
        if (_items.value.any { it.runId == runId && it.id in inFlight }) retiredWhileInFlight[runId] = cancelled
        val left = _items.value.filter { it.runId == runId && it.id !in inFlight }
        if (left.isEmpty()) return@synchronized emptyList()
        _items.value = _items.value.filterNot { it.id in left.map { l -> l.id }.toSet() }
        _undelivered.value = pruned(_undelivered.value + left.map { UndeliveredMessage(it, cancelled) })
        save(_items.value)
        left
    }

    /** The chat took these undelivered words (queued as its next message) or the person dismissed them. */
    fun forgetUndelivered(ids: Collection<String>) = synchronized(lock) {
        if (_undelivered.value.none { it.message.id in ids }) return@synchronized
        _undelivered.value = _undelivered.value.filterNot { it.message.id in ids }
        save(_items.value)
    }

    fun enqueue(runId: String, chatId: String, text: String): OfflineMessage = synchronized(lock) {
        val m = OfflineMessage(newId(), runId, chatId, text, clock())
        _items.value = _items.value + m
        save(_items.value)
        m
    }

    fun forRun(runId: String): List<OfflineMessage> = _items.value.filter { it.runId == runId }

    fun remove(id: String) = synchronized(lock) {
        _items.value = _items.value.filterNot { it.id == id }
        save(_items.value)
    }

    fun dropRun(runId: String) = synchronized(lock) {
        if (_items.value.none { it.runId == runId }) return@synchronized
        _items.value = _items.value.filterNot { it.runId == runId }
        save(_items.value)
    }

    /** Sends [only] (all when null) in order; [send] false = cannot go yet (kept, and the rest of that run waits). */
    suspend fun flush(only: String? = null, send: suspend (OfflineMessage) -> Boolean): Int {
        var sent = 0
        val blocked = HashSet<String>()
        for (m in _items.value.filter { only == null || it.runId == only }) {
            if (m.runId in blocked) continue
            if (!synchronized(lock) { _items.value.any { it.id == m.id } && inFlight.add(m.id) }) continue
            var ok = false
            try { ok = runCatching { send(m) }.getOrDefault(false) } finally {
                synchronized(lock) {
                    inFlight -= m.id
                    // RV-PB2 SHOULD-2: the delivered word leaves in the same lock as its in-flight mark (a retire() in between
                    // cannot move it to « undelivered »), and a retire mark left for this run is cleared (no stale retire later).
                    if (ok) {
                        remove(m.id)
                        if (inFlight.none { id -> _items.value.any { it.id == id && it.runId == m.runId } }) retiredWhileInFlight.remove(m.runId)
                    }
                }
            }
            if (ok) sent++ else {
                blocked += m.runId
                // The run ended while these words were in flight and did not take them: they join the undelivered ones.
                val cancelled = synchronized(lock) { retiredWhileInFlight.remove(m.runId) }
                if (cancelled != null) retire(m.runId, cancelled)
            }
        }
        return sent
    }

    /**
     * PB2-7 (RV-H6b2 S3): undelivered words do not pile up forever in offline.json. Words the person stopped (cancelled)
     * are forgotten after [CANCELLED_TTL_MS]; at most [MAX_UNDELIVERED] are kept (the oldest go first).
     */
    private fun pruned(list: List<UndeliveredMessage>): List<UndeliveredMessage> {
        val now = clock()
        val kept = list.filterNot { it.cancelled && now - it.message.createdAt > CANCELLED_TTL_MS }
        return if (kept.size > MAX_UNDELIVERED) kept.sortedBy { it.message.createdAt }.takeLast(MAX_UNDELIVERED) else kept
    }

    private fun loadUndelivered(): List<UndeliveredMessage> = runCatching {
        if (!file.isFile) return emptyList()
        val o = JSONObject(file.readText())
        if (o.optInt("schema") != SCHEMA) return emptyList()
        val a = o.optJSONArray("undelivered") ?: return emptyList()
        (0 until a.length()).mapNotNull { i ->
            val m = a.optJSONObject(i) ?: return@mapNotNull null
            UndeliveredMessage(
                OfflineMessage(m.getString("id"), m.getString("runId"), m.optString("chatId"), m.getString("text"), m.optLong("createdAt")),
                m.optBoolean("cancelled", true),
            )
        }
    }.getOrDefault(emptyList())

    private fun load(): List<OfflineMessage> = runCatching {
        if (!file.isFile) return emptyList()
        val o = JSONObject(file.readText())
        if (o.optInt("schema") != SCHEMA) return emptyList()
        val a = o.optJSONArray("messages") ?: return emptyList()
        (0 until a.length()).mapNotNull { i ->
            val m = a.optJSONObject(i) ?: return@mapNotNull null
            OfflineMessage(m.getString("id"), m.getString("runId"), m.optString("chatId"), m.getString("text"), m.optLong("createdAt"))
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<OfflineMessage>) {
        val a = JSONArray()
        list.forEach { m ->
            a.put(JSONObject().put("id", m.id).put("runId", m.runId).put("chatId", m.chatId).put("text", m.text).put("createdAt", m.createdAt))
        }
        val u = JSONArray()
        _undelivered.value.forEach { x ->
            val m = x.message
            u.put(JSONObject().put("id", m.id).put("runId", m.runId).put("chatId", m.chatId).put("text", m.text).put("createdAt", m.createdAt).put("cancelled", x.cancelled))
        }
        val text = JSONObject().put("schema", SCHEMA).put("messages", a).put("undelivered", u).toString()
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
        }
    }

    companion object {
        const val SCHEMA = 1
        const val CANCELLED_TTL_MS = 7L * 24 * 60 * 60 * 1000
        const val MAX_UNDELIVERED = 100
        fun forApp(filesDir: File) = OfflineQueue(File(filesDir, "outlaw/offline_queue.json"))
    }
}
